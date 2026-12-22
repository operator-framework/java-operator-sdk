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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Content of {@value ResultsIndexer#HISTORY_FILE}: every measurement of every run as a time series,
 * so that the results can be charted from a single file.
 *
 * @param runs the runs in the same order as in {@value ResultsIndexer#INDEX_FILE}
 * @param series one entry per measurement of a test, the points refer to {@code runs} by index
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResultsHistory(List<ResultsIndex.Run> runs, List<Series> series) {

  /**
   * The values of one measurement over time. A measurement is identified by all of its attributes,
   * so a change of the unit or of the parameters starts a new series.
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Series(
      String type,
      String testClass,
      String testMethod,
      String name,
      String unit,
      Map<String, String> params,
      boolean higherIsBetter,
      List<Point> points) {}

  /**
   * @param run index of the run in {@link ResultsHistory#runs()}
   */
  @JsonIgnoreProperties(ignoreUnknown = true)
  public record Point(
      int run, double value, @JsonInclude(JsonInclude.Include.NON_NULL) Double error) {}

  private record Key(
      String type,
      String testClass,
      String testMethod,
      String name,
      String unit,
      Map<String, String> params) {}

  private static final Comparator<Key> KEY_ORDER =
      Comparator.comparing(Key::type)
          .thenComparing(Key::testClass)
          .thenComparing(Key::testMethod)
          .thenComparing(Key::unit)
          .thenComparing(Key::name)
          .thenComparing(key -> key.params().toString());

  /**
   * @param runs the runs, oldest first
   * @param resultsByRun the results of each run, in the same order as {@code runs}
   */
  static ResultsHistory of(List<ResultsIndex.Run> runs, List<List<TestResult>> resultsByRun) {
    var pointsByKey = new HashMap<Key, List<Point>>();
    for (int run = 0; run < resultsByRun.size(); run++) {
      for (var result : resultsByRun.get(run)) {
        for (var measurement : result.measurements()) {
          var key =
              new Key(
                  result.type(),
                  result.testClass(),
                  result.testMethod(),
                  measurement.name(),
                  measurement.unit(),
                  measurement.params() == null ? Map.of() : new TreeMap<>(measurement.params()));
          pointsByKey
              .computeIfAbsent(key, k -> new ArrayList<>())
              .add(new Point(run, measurement.value(), measurement.error()));
        }
      }
    }
    var series =
        pointsByKey.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(KEY_ORDER))
            .map(
                entry -> {
                  var key = entry.getKey();
                  return new Series(
                      key.type(),
                      key.testClass(),
                      key.testMethod(),
                      key.name(),
                      key.unit(),
                      key.params(),
                      Measurement.higherIsBetter(key.unit()),
                      entry.getValue());
                })
            .toList();
    return new ResultsHistory(runs, series);
  }
}
