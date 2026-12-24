/*
 * Copyright Java Operator SDK Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.javaoperatorsdk.operator.performance.results;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.javaoperatorsdk.operator.performance.results.ResultsComparator.Comparison;
import io.javaoperatorsdk.operator.performance.results.ResultsComparator.Verdict;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ResultsComparatorTest {

  private static final double THRESHOLD = 10;
  private static final RunMetadata BASE =
      new RunMetadata("1", "aaaaaaa", "2026-12-01T10:00:00Z", "main", "2026-12-01T11:00:00Z");
  private static final RunMetadata HEAD =
      new RunMetadata("2", "bbbbbbb", "2026-12-02T10:00:00Z", "pr", "2026-12-02T11:00:00Z");

  @Test
  void lowerThroughputIsARegression() {
    assertThat(verdict(throughput(1000, null), throughput(800, null)))
        .isEqualTo(Verdict.REGRESSION);
    assertThat(verdict(throughput(1000, null), throughput(1200, null)))
        .isEqualTo(Verdict.IMPROVEMENT);
  }

  @Test
  void longerDurationIsARegression() {
    assertThat(verdict(millis(100), millis(120))).isEqualTo(Verdict.REGRESSION);
    assertThat(verdict(millis(100), millis(80))).isEqualTo(Verdict.IMPROVEMENT);
  }

  @Test
  void changesWithinTheThresholdAreUnchanged() {
    assertThat(verdict(throughput(1000, null), throughput(910, null))).isEqualTo(Verdict.UNCHANGED);
  }

  @Test
  void changesWithinTheErrorMarginsAreUnchanged() {
    assertThat(verdict(throughput(1000, 150.0), throughput(800, 60.0)))
        .isEqualTo(Verdict.UNCHANGED);
    assertThat(verdict(throughput(1000, 50.0), throughput(800, 60.0)))
        .isEqualTo(Verdict.REGRESSION);
  }

  @Test
  void listsNewAndRemovedMeasurementsAfterChangedOnes() {
    var base =
        List.of(
            result("onAddOrUpdate", throughput(1000, null)),
            result("removedBenchmark", throughput(10, null)));
    var head =
        List.of(
            result("onAddOrUpdate", throughput(500, null)),
            result("newBenchmark", throughput(10, null)));

    var comparisons = ResultsComparator.compare(base, head, THRESHOLD);

    assertThat(comparisons)
        .extracting(Comparison::testMethod, Comparison::verdict)
        .containsExactly(
            tuple("onAddOrUpdate", Verdict.REGRESSION),
            tuple("newBenchmark", Verdict.NEW),
            tuple("removedBenchmark", Verdict.REMOVED));
    assertThat(comparisons.get(0).changePercent()).isEqualTo(-50.0);
  }

  @Test
  void matchesMeasurementsByTheirParameters() {
    var base =
        List.of(
            result(
                "onAddOrUpdate",
                jmh("secondaryCount=10", 1000, "10"),
                jmh("secondaryCount=100", 100, "100")));
    var head =
        List.of(
            result(
                "onAddOrUpdate",
                jmh("secondaryCount=100", 50, "100"),
                jmh("secondaryCount=10", 1000, "10")));

    assertThat(ResultsComparator.compare(base, head, THRESHOLD))
        .extracting(Comparison::name, Comparison::verdict)
        .containsExactly(
            tuple("secondaryCount=100", Verdict.REGRESSION),
            tuple("secondaryCount=10", Verdict.UNCHANGED));
  }

  @Test
  void rendersAMarkedCommentWithTheRegressionsFirst(@TempDir Path directory) throws IOException {
    var baseResults = directory.resolve("base");
    var headResults = directory.resolve("head");
    write(baseResults, BASE, result("handleSingleEvent", throughput(2000, 20.0)));
    write(headResults, HEAD, result("handleSingleEvent", throughput(1000, 10.0)));

    var markdown = ResultsComparator.compare(baseResults, headResults, THRESHOLD);

    assertThat(markdown)
        .startsWith(ResultsComparator.MARKER)
        .contains("⚠️ **1 regression** compared to the base commit `aaaaaaa`")
        .contains(
            "| 🔴 regression | `SomeBenchmark.handleSingleEvent` | `score` | 2,000 ± 20.00 ops/ms"
                + " | 1,000 ± 10.00 ops/ms | -50.0% |");
  }

  @Test
  void reportsMissingBaselineWithoutNeedingHeadResults(@TempDir Path directory) throws IOException {
    var markdown =
        ResultsComparator.compare(
            directory.resolve("no-base"), directory.resolve("no-head"), THRESHOLD);

    assertThat(markdown).startsWith(ResultsComparator.MARKER).contains("No baseline");
  }

  private static Verdict verdict(Measurement base, Measurement head) {
    return ResultsComparator.verdict(base, head, THRESHOLD);
  }

  private static Measurement throughput(double value, Double error) {
    return new Measurement("score", value, "ops/ms", Map.of(), error);
  }

  private static Measurement millis(double value) {
    return new Measurement("create", value, Measurement.MILLISECONDS);
  }

  private static Measurement jmh(String name, double value, String secondaryCount) {
    return new Measurement(name, value, "ops/ms", Map.of("secondaryCount", secondaryCount), null);
  }

  private static TestResult result(String method, Measurement... measurements) {
    return TestResult.of(
        PerformanceTest.JMH, "com.acme.SomeBenchmark", method, HEAD, List.of(measurements));
  }

  private static void write(Path resultsDirectory, RunMetadata run, TestResult result) {
    new ResultsWriter(resultsDirectory, run).write(result);
  }
}
