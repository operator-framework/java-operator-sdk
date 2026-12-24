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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Compares the results of two runs, the base and the head of a pull request measured on the same
 * machine, and renders the comparison as markdown for a pull request comment:
 *
 * <pre>
 * java -cp performance-results-tools.jar \
 *   io.javaoperatorsdk.operator.performance.results.ResultsComparator \
 *   &lt;base results dir&gt; &lt;head results dir&gt; &lt;threshold %&gt; &lt;markdown file&gt;
 * </pre>
 *
 * <p>A measurement only counts as changed if it differs by more than the threshold and, when both
 * runs report an error margin, by more than the two margins together. A base results directory
 * without a run means there is nothing to compare with, for example when the benchmarks are new.
 */
public final class ResultsComparator {

  /** Lets the pull request comment be found and updated instead of adding a new one every run. */
  public static final String MARKER = "<!-- josdk-performance-check -->";

  /** Declared in the order the comparisons are listed in. */
  public enum Verdict {
    REGRESSION,
    IMPROVEMENT,
    NEW,
    REMOVED,
    UNCHANGED
  }

  /**
   * @param base the measurement of the base run, {@code null} for new measurements
   * @param head the measurement of the head run, {@code null} for removed measurements
   */
  public record Comparison(
      String testClass,
      String testMethod,
      String name,
      Map<String, String> params,
      Measurement base,
      Measurement head,
      Verdict verdict) {

    /** Relative change from base to head, {@code null} if one of them is missing or zero. */
    public Double changePercent() {
      if (base == null || head == null || base.value() == 0) {
        return null;
      }
      return (head.value() - base.value()) / Math.abs(base.value()) * 100;
    }
  }

  private record Key(
      String type, String testClass, String testMethod, String name, Map<String, String> params) {}

  private ResultsComparator() {}

  public static void main(String[] args) throws IOException {
    if (args.length != 4) {
      System.err.println(
          "Usage: "
              + ResultsComparator.class.getName()
              + " <base results dir> <head results dir> <threshold %> <markdown file>");
      System.exit(1);
      return;
    }
    var markdown = compare(Path.of(args[0]), Path.of(args[1]), Double.parseDouble(args[2]));
    Files.writeString(Path.of(args[3]), markdown, StandardCharsets.UTF_8);
  }

  /** Compares the single run of each results directory and renders the outcome as markdown. */
  public static String compare(Path baseResults, Path headResults, double thresholdPercent)
      throws IOException {
    var base = singleRun(baseResults);
    if (base.isEmpty()) {
      return MARKER
          + "\n### Performance check\n\n"
          + "No baseline: the base commit has no benchmark results, so there is nothing to"
          + " compare with.\n";
    }
    var head =
        singleRun(headResults)
            .orElseThrow(() -> new IllegalArgumentException("No run found in " + headResults));
    var comparisons =
        compare(
            ResultsIndexer.results(baseResults.resolve(base.get().directory())),
            ResultsIndexer.results(headResults.resolve(head.directory())),
            thresholdPercent);
    return markdown(comparisons, base.get().commitAbbrev(), thresholdPercent);
  }

  /** Matches the measurements of two runs, ordered by verdict and then by benchmark. */
  public static List<Comparison> compare(
      List<TestResult> base, List<TestResult> head, double thresholdPercent) {
    var baseMeasurements = byKey(base);
    var headMeasurements = byKey(head);
    var comparisons = new ArrayList<Comparison>();
    headMeasurements.forEach(
        (key, measurement) -> {
          var baseMeasurement = baseMeasurements.get(key);
          var verdict =
              baseMeasurement == null
                  ? Verdict.NEW
                  : verdict(baseMeasurement, measurement, thresholdPercent);
          comparisons.add(comparison(key, baseMeasurement, measurement, verdict));
        });
    baseMeasurements.forEach(
        (key, measurement) -> {
          if (!headMeasurements.containsKey(key)) {
            comparisons.add(comparison(key, measurement, null, Verdict.REMOVED));
          }
        });
    comparisons.sort(
        Comparator.comparing(Comparison::verdict)
            .thenComparing(Comparison::testClass)
            .thenComparing(Comparison::testMethod)
            .thenComparing(Comparison::name));
    return comparisons;
  }

  static Verdict verdict(Measurement base, Measurement head, double thresholdPercent) {
    if (base.value() == 0) {
      return Verdict.UNCHANGED;
    }
    var difference = head.value() - base.value();
    if (Math.abs(difference / base.value()) * 100 <= thresholdPercent) {
      return Verdict.UNCHANGED;
    }
    if (base.error() != null
        && head.error() != null
        && Math.abs(difference) <= base.error() + head.error()) {
      return Verdict.UNCHANGED;
    }
    var improved = head.higherIsBetter() ? difference > 0 : difference < 0;
    return improved ? Verdict.IMPROVEMENT : Verdict.REGRESSION;
  }

  static String markdown(List<Comparison> comparisons, String baseCommit, double thresholdPercent) {
    var counts = new LinkedHashMap<Verdict, Long>();
    for (var verdict : Verdict.values()) {
      counts.put(verdict, comparisons.stream().filter(c -> c.verdict() == verdict).count());
    }
    var regressions = counts.get(Verdict.REGRESSION);
    var summary = new ArrayList<String>();
    summary.add(
        regressions > 0
            ? "⚠️ **" + plural(regressions, "regression") + "**"
            : "✅ **No regressions**");
    if (counts.get(Verdict.IMPROVEMENT) > 0) {
      summary.add(plural(counts.get(Verdict.IMPROVEMENT), "improvement"));
    }
    if (counts.get(Verdict.NEW) > 0) {
      summary.add(counts.get(Verdict.NEW) + " new");
    }
    if (counts.get(Verdict.REMOVED) > 0) {
      summary.add(counts.get(Verdict.REMOVED) + " removed");
    }

    var markdown = new StringBuilder();
    markdown.append(MARKER).append("\n### Performance check\n\n");
    markdown
        .append(String.join(", ", summary))
        .append(" compared to the base commit `")
        .append(baseCommit)
        .append("`.\n\n");
    markdown
        .append("A change counts when it is larger than ")
        .append(String.format(Locale.ROOT, "%.0f%%", thresholdPercent))
        .append(" and outside the error margins of both runs. Base and PR ran on the same runner,")
        .append(" but shared runners are noisy, so re-run the check to confirm a regression.\n\n");
    markdown.append("| | Benchmark | Case | Base | PR | Change |\n");
    markdown.append("|---|---|---|---|---|---|\n");
    for (var comparison : comparisons) {
      markdown
          .append("| ")
          .append(label(comparison.verdict()))
          .append(" | `")
          .append(cell(simpleName(comparison.testClass()) + "." + comparison.testMethod()))
          .append("` | `")
          .append(cell(caseOf(comparison)))
          .append("` | ")
          .append(format(comparison.base()))
          .append(" | ")
          .append(format(comparison.head()))
          .append(" | ")
          .append(
              Optional.ofNullable(comparison.changePercent())
                  .map(change -> String.format(Locale.ROOT, "%+.1f%%", change))
                  .orElse(""))
          .append(" |\n");
    }
    return markdown.toString();
  }

  private static Optional<ResultsIndex.Run> singleRun(Path resultsDirectory) throws IOException {
    if (!Files.isDirectory(resultsDirectory)) {
      return Optional.empty();
    }
    var runs = ResultsIndexer.index(resultsDirectory).runs();
    if (runs.size() > 1) {
      throw new IllegalArgumentException(
          "Expected the results of a single run in " + resultsDirectory + ", found " + runs.size());
    }
    return runs.stream().findFirst();
  }

  private static Map<Key, Measurement> byKey(List<TestResult> results) {
    var measurements = new LinkedHashMap<Key, Measurement>();
    for (var result : results) {
      for (var measurement : result.measurements()) {
        var params =
            measurement.params() == null
                ? Map.<String, String>of()
                : new TreeMap<>(measurement.params());
        measurements.put(
            new Key(
                result.type(), result.testClass(), result.testMethod(), measurement.name(), params),
            measurement);
      }
    }
    return measurements;
  }

  private static Comparison comparison(
      Key key, Measurement base, Measurement head, Verdict verdict) {
    return new Comparison(
        key.testClass(), key.testMethod(), key.name(), key.params(), base, head, verdict);
  }

  private static String label(Verdict verdict) {
    return switch (verdict) {
      case REGRESSION -> "🔴 regression";
      case IMPROVEMENT -> "🟢 improvement";
      case NEW -> "🆕 new";
      case REMOVED -> "➖ removed";
      case UNCHANGED -> "⚪ unchanged";
    };
  }

  private static String caseOf(Comparison comparison) {
    var params =
        comparison.params().entrySet().stream()
            .map(param -> param.getKey() + "=" + param.getValue())
            .collect(Collectors.joining(","));
    if (params.isEmpty() || params.equals(comparison.name())) {
      return comparison.name();
    }
    return comparison.name() + " (" + params + ")";
  }

  private static String format(Measurement measurement) {
    if (measurement == null) {
      return "";
    }
    var error = measurement.error() == null ? "" : " ± " + number(measurement.error());
    return number(measurement.value()) + error + " " + cell(measurement.unit());
  }

  private static String number(double value) {
    var magnitude = Math.abs(value);
    if (magnitude >= 100) {
      return String.format(Locale.ROOT, "%,.0f", value);
    }
    if (magnitude >= 1) {
      return String.format(Locale.ROOT, "%.2f", value);
    }
    return String.format(Locale.ROOT, "%.3g", value);
  }

  private static String simpleName(String className) {
    return className.substring(className.lastIndexOf('.') + 1);
  }

  /** Keeps a value from breaking the table or the code span it is rendered in. */
  private static String cell(String value) {
    return value == null ? "" : value.replace("|", "\\|").replace("`", "'").replace("\n", " ");
  }

  private static String plural(long count, String noun) {
    return count + " " + noun + (count == 1 ? "" : "s");
  }
}
