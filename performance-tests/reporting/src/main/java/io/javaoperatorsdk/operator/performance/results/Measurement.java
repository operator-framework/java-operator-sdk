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

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A single measured value of a performance test.
 *
 * @param name identifies the measurement within a test, e.g. {@code create} or {@code total}
 * @param value the measured value
 * @param unit unit of the value, e.g. {@code ms} or {@code ops/s}
 * @param params what the measurement was parameterized with, e.g. {@code resourceCount=100}
 * @param error margin of error of the value in the same unit, if the measurement provides one, like
 *     the 99.9% confidence interval of a JMH score
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Measurement(
    String name,
    double value,
    String unit,
    Map<String, String> params,
    @JsonInclude(JsonInclude.Include.NON_NULL) Double error) {

  public static final String MILLISECONDS = "ms";

  public Measurement(String name, double value, String unit, Map<String, String> params) {
    this(name, value, unit, params, null);
  }

  public Measurement(String name, double value, String unit) {
    this(name, value, unit, Map.of());
  }

  /** Whether a bigger value is the better one, true for throughput units like {@code ops/ms}. */
  public boolean higherIsBetter() {
    return higherIsBetter(unit);
  }

  static boolean higherIsBetter(String unit) {
    return unit != null && (unit.startsWith("ops/") || unit.endsWith("/s"));
  }
}
