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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ResultsIndexerTest {

  private static final RunMetadata OLDER =
      new RunMetadata("1", "aaaaaaa", "2026-12-01T10:00:00Z", "main", "2026-12-01T11:00:00Z");
  private static final RunMetadata NEWER =
      new RunMetadata("2", "bbbbbbb", "2026-12-02T10:00:00Z", "main", "2026-12-02T11:00:00Z");

  @Test
  void historyHasASeriesPerMeasurementWithPointsReferringToRuns(@TempDir Path resultsDirectory)
      throws IOException {
    write(
        resultsDirectory,
        NEWER,
        jmh("secondaryCount=10", 900, 9.0),
        jmh("secondaryCount=100", 80, 2.0));
    write(resultsDirectory, OLDER, jmh("secondaryCount=10", 1000, 10.0));

    var history = ResultsIndexer.history(resultsDirectory, ResultsIndexer.index(resultsDirectory));

    assertThat(history.runs())
        .map(ResultsIndex.Run::commitAbbrev)
        .containsExactly("aaaaaaa", "bbbbbbb");
    assertThat(history.series())
        .extracting(
            ResultsHistory.Series::name, ResultsHistory.Series::unit, s -> s.points().size())
        .containsExactly(
            tuple("secondaryCount=10", "ops/ms", 2), tuple("secondaryCount=100", "ops/ms", 1));
    var series = history.series().get(0);
    assertThat(series.higherIsBetter()).isTrue();
    assertThat(series.params()).containsExactly(Map.entry("secondaryCount", "10"));
    assertThat(series.points())
        .containsExactly(
            new ResultsHistory.Point(0, 1000, 10.0), new ResultsHistory.Point(1, 900, 9.0));
    assertThat(history.series().get(1).points())
        .containsExactly(new ResultsHistory.Point(1, 80, 2.0));
  }

  @Test
  void regeneratingWithoutNewResultsLeavesTheFilesUnchanged(@TempDir Path resultsDirectory)
      throws IOException {
    write(resultsDirectory, OLDER, jmh("secondaryCount=10", 1000, 10.0));
    write(resultsDirectory, NEWER, jmh("secondaryCount=10", 900, null));

    ResultsIndexer.main(new String[] {resultsDirectory.toString()});
    var index = Files.readString(resultsDirectory.resolve(ResultsIndexer.INDEX_FILE));
    var history = Files.readString(resultsDirectory.resolve(ResultsIndexer.HISTORY_FILE));
    ResultsIndexer.main(new String[] {resultsDirectory.toString()});

    assertThat(resultsDirectory.resolve(ResultsIndexer.INDEX_FILE)).content().isEqualTo(index);
    assertThat(resultsDirectory.resolve(ResultsIndexer.HISTORY_FILE)).content().isEqualTo(history);
    assertThat(history).doesNotContain("\"error\" : null");
  }

  private static Measurement jmh(String name, double value, Double error) {
    var count = name.substring(name.indexOf('=') + 1);
    return new Measurement(name, value, "ops/ms", Map.of("secondaryCount", count), error);
  }

  private static void write(Path resultsDirectory, RunMetadata run, Measurement... measurements) {
    new ResultsWriter(resultsDirectory, run)
        .write(
            TestResult.of(
                PerformanceTest.JMH,
                "com.acme.IndexBenchmark",
                "onAddOrUpdate",
                run,
                List.of(measurements)));
  }
}
