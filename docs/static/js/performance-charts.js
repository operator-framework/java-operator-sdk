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
(function () {
  "use strict";

  const SVG_NS = "http://www.w3.org/2000/svg";
  const SERIES_SLOTS = 8;
  const DEFAULT_RANGE = 50;
  const MARKERS_UP_TO = 30;
  const HEIGHT = 240;
  const MARGIN = { top: 12, right: 16, bottom: 28, left: 56 };
  const TYPES = [
    { type: "jmh", title: "JMH benchmarks" },
    { type: "in-process", title: "In-process tests" },
    { type: "e2e", title: "End-to-end tests" },
  ];
  const COMMIT = /^[0-9a-f]{7,40}$/;

  const integerFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 0 });
  const decimalFormat = new Intl.NumberFormat("en-US", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  });
  const tickFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 2 });
  const compactTickFormat = new Intl.NumberFormat("en-US", {
    notation: "compact",
    maximumFractionDigits: 1,
  });

  function el(tag, className, text) {
    const element = document.createElement(tag);
    if (className) element.className = className;
    if (text !== undefined) element.textContent = text;
    return element;
  }

  function svg(tag, attributes) {
    const element = document.createElementNS(SVG_NS, tag);
    for (const [name, value] of Object.entries(attributes || {})) {
      element.setAttribute(name, value);
    }
    return element;
  }

  function seriesColor(slot) {
    return "var(--perf-series-" + (slot + 1) + ")";
  }

  function formatValue(value) {
    const magnitude = Math.abs(value);
    if (magnitude >= 100) return integerFormat.format(value);
    if (magnitude >= 1) return decimalFormat.format(value);
    return value.toPrecision(3);
  }

  function formatMeasurement(point, unit) {
    const error = point.error == null ? "" : " ± " + formatValue(point.error);
    return formatValue(point.value) + error + " " + unit;
  }

  function formatDate(timestamp) {
    const date = new Date(timestamp);
    return isNaN(date) ? String(timestamp) : date.toISOString().slice(0, 10);
  }

  function simpleName(className) {
    return className.substring(className.lastIndexOf(".") + 1);
  }

  function paramsText(params) {
    return Object.entries(params || {})
      .map(([name, value]) => name + "=" + value)
      .join(",");
  }

  function niceStep(range, count) {
    const raw = range / count;
    const magnitude = Math.pow(10, Math.floor(Math.log10(raw)));
    const normalized = raw / magnitude;
    const step = normalized < 1.5 ? 1 : normalized < 3 ? 2 : normalized < 7 ? 5 : 10;
    return step * magnitude;
  }

  function niceTicks(min, max) {
    if (min === max) {
      const padding = Math.abs(min) * 0.1 || 1;
      min -= padding;
      max += padding;
    }
    const step = niceStep(max - min, 4);
    let start = Math.floor(min / step) * step;
    if (min >= 0 && start < 0) start = 0;
    const ticks = [];
    for (let tick = start; tick < max + step / 2; tick += step) {
      ticks.push(Number(tick.toPrecision(12)));
    }
    if (ticks.length < 2) ticks.push(Number((start + step).toPrecision(12)));
    return ticks;
  }

  /** Groups the series into one chart per test and unit, colors are fixed per series. */
  function groupCharts(series) {
    const charts = new Map();
    for (const entry of series) {
      const key = [entry.type, entry.testClass, entry.testMethod, entry.unit].join("\u0000");
      if (!charts.has(key)) {
        charts.set(key, {
          type: entry.type,
          testClass: entry.testClass,
          testMethod: entry.testMethod,
          unit: entry.unit,
          higherIsBetter: entry.higherIsBetter,
          series: [],
        });
      }
      charts.get(key).series.push(entry);
    }
    for (const chart of charts.values()) {
      // measurements without parameters, like the total duration of a test, share the scenario
      const params = chart.series.map((entry) => paramsText(entry.params)).filter(Boolean);
      const shared =
        params.length > 0 &&
        params.every((text) => text === params[0]) &&
        chart.series.every((entry) => entry.name !== params[0]);
      chart.commonParams = shared ? params[0] : "";
      for (const entry of chart.series) {
        const text = paramsText(entry.params);
        entry.label =
          shared || !text || text === entry.name ? entry.name : entry.name + " (" + text + ")";
      }
      chart.series.sort((a, b) => a.label.localeCompare(b.label, "en", { numeric: true }));
      chart.series.forEach((entry, index) => (entry.slot = index));
    }
    return [...charts.values()];
  }

  class Dashboard {
    constructor(root, history) {
      this.root = root;
      this.runs = history.runs;
      this.repositoryUrl = root.dataset.repositoryUrl || "";
      this.charts = groupCharts(history.series || []);
      this.branches = [...new Set(this.runs.map((run) => run.branch))].sort((a, b) =>
        a === "main" ? -1 : b === "main" ? 1 : a.localeCompare(b),
      );
      this.branch = this.branches[0];
      this.range = DEFAULT_RANGE;
      this.views = [];
    }

    render() {
      this.status = el("p", "perf-status");
      this.body = el("div");
      this.root.replaceChildren(this.controls(), this.status, this.body);
      this.update();
      let width = this.root.clientWidth;
      new ResizeObserver(() => {
        if (this.root.clientWidth !== width) {
          width = this.root.clientWidth;
          this.views.forEach((view) => view.draw());
        }
      }).observe(this.root);
    }

    controls() {
      const controls = el("div", "perf-controls");
      controls.append(
        this.select(
          "Branch",
          this.branches.map((branch) => [branch, branch]),
          this.branch,
          (value) => (this.branch = value),
        ),
        this.select(
          "Range",
          [
            [String(DEFAULT_RANGE), "Last " + DEFAULT_RANGE + " runs"],
            ["0", "All runs"],
          ],
          String(this.range),
          (value) => (this.range = Number(value)),
        ),
      );
      return controls;
    }

    select(labelText, options, selected, onChange) {
      const label = el("label", null, labelText);
      const select = el("select", "form-select form-select-sm w-auto");
      for (const [value, text] of options) {
        const option = el("option", null, text);
        option.value = value;
        option.selected = value === selected;
        select.append(option);
      }
      select.addEventListener("change", () => {
        onChange(select.value);
        this.update();
      });
      label.append(select);
      return label;
    }

    update() {
      let runs = this.runs
        .map((run, index) => ({ run, index }))
        .filter((entry) => entry.run.branch === this.branch);
      if (this.range > 0) runs = runs.slice(-this.range);
      const positions = new Map(runs.map((entry, position) => [entry.index, position]));
      const latest = runs[runs.length - 1].run;
      this.status.textContent =
        runs.length +
        (runs.length === 1 ? " run" : " runs") +
        " of " +
        this.branch +
        ", the latest for " +
        latest.commitAbbrev +
        " from " +
        formatDate(latest.commitTimestamp) +
        ".";

      this.views = [];
      const sections = [];
      const known = TYPES.map((type) => type.type);
      const types = [
        ...TYPES,
        ...[...new Set(this.charts.map((chart) => chart.type))]
          .filter((type) => !known.includes(type))
          .map((type) => ({ type, title: type })),
      ];
      for (const { type, title } of types) {
        const views = this.charts
          .filter((chart) => chart.type === type)
          .map((chart) => new ChartView(chart, runs, positions, this.repositoryUrl))
          .filter((view) => view.series.length > 0);
        if (views.length === 0) continue;
        const section = el("section", "perf-section");
        const grid = el("div", "perf-grid");
        views.forEach((view) => grid.append(view.card));
        section.append(el("h2", null, title), grid);
        sections.push(section);
        this.views.push(...views);
      }
      this.body.replaceChildren(...sections);
      this.views.forEach((view) => view.draw());
    }
  }

  class ChartView {
    constructor(chart, runs, positions, repositoryUrl) {
      this.chart = chart;
      this.runs = runs.map((entry) => entry.run);
      this.repositoryUrl = repositoryUrl;
      this.series = chart.series
        .map((entry) => ({
          ...entry,
          points: entry.points
            .filter((point) => positions.has(point.run))
            .map((point) => ({ ...point, x: positions.get(point.run) })),
        }))
        .filter((entry) => entry.points.length > 0);
      this.drawn = this.series.slice(0, SERIES_SLOTS);
      if (this.series.length > 0) this.card = this.createCard();
    }

    get title() {
      return simpleName(this.chart.testClass) + "." + this.chart.testMethod;
    }

    createCard() {
      const card = el("article", "perf-card");
      const title = el("h3", null, this.title);
      title.title = this.chart.testClass + "." + this.chart.testMethod;
      const subtitle = [
        this.chart.unit,
        (this.chart.higherIsBetter ? "higher" : "lower") + " is better",
      ];
      if (this.chart.commonParams) subtitle.push(this.chart.commonParams);
      card.append(title, el("p", "perf-subtitle", subtitle.join(" · ")));

      if (this.drawn.length > 1) {
        const legend = el("ul", "perf-legend");
        for (const entry of this.drawn) {
          const item = el("li");
          const key = el("span", "perf-key");
          key.style.background = seriesColor(entry.slot);
          item.append(key, el("span", null, entry.label));
          legend.append(item);
        }
        card.append(legend);
      }

      this.container = el("div", "perf-chart");
      this.container.tabIndex = 0;
      this.container.setAttribute(
        "aria-label",
        this.title + " over " + this.runs.length + " runs, use the arrow keys to read the values",
      );
      this.tooltip = el("div", "perf-tooltip");
      this.tooltip.hidden = true;
      this.tooltip.setAttribute("aria-live", "polite");
      card.append(this.container);
      if (this.series.length > this.drawn.length) {
        card.append(
          el(
            "p",
            "perf-note",
            this.series.length - this.drawn.length + " more series only in the data table.",
          ),
        );
      }
      card.append(this.createTable());
      this.bindInteraction();
      return card;
    }

    draw() {
      const width = Math.max(280, this.container.clientWidth);
      const count = this.runs.length;
      const values = this.drawn.flatMap((entry) => entry.points.map((point) => point.value));
      const ticks = niceTicks(Math.min(...values), Math.max(...values));
      const low = ticks[0];
      const high = ticks[ticks.length - 1];
      const plotHeight = HEIGHT - MARGIN.top - MARGIN.bottom;
      const y = (value) => MARGIN.top + plotHeight - ((value - low) / (high - low)) * plotHeight;

      const endLabels = this.endLabels(y);
      const right = endLabels
        ? 8 + Math.max(...endLabels.map((label) => label.text.length)) * 6.5
        : MARGIN.right;
      const plotWidth = width - MARGIN.left - right;
      const x = (position) =>
        count === 1
          ? MARGIN.left + plotWidth / 2
          : MARGIN.left + (position * plotWidth) / (count - 1);
      this.scale = { x, y, plotWidth };

      const chart = svg("svg", {
        viewBox: "0 0 " + width + " " + HEIGHT,
        height: HEIGHT,
        role: "img",
        "aria-label": this.title + ", " + this.chart.unit,
      });

      const compact = Math.max(Math.abs(low), Math.abs(high)) >= 10000;
      for (const tick of ticks) {
        chart.append(
          svg("line", {
            class: "perf-gridline",
            x1: MARGIN.left,
            x2: width - right,
            y1: y(tick),
            y2: y(tick),
          }),
        );
        const label = svg("text", { x: MARGIN.left - 8, y: y(tick) + 4, "text-anchor": "end" });
        label.textContent = (compact ? compactTickFormat : tickFormat).format(tick);
        chart.append(label);
      }
      chart.append(
        svg("line", {
          class: "perf-baseline",
          x1: MARGIN.left,
          x2: width - right,
          y1: MARGIN.top + plotHeight,
          y2: MARGIN.top + plotHeight,
        }),
      );

      const step = Math.max(1, Math.ceil((count * 64) / Math.max(plotWidth, 1)));
      for (let position = count - 1; position >= 0; position -= step) {
        const last = position === count - 1 && count > 1;
        const label = svg("text", {
          x: x(position),
          y: HEIGHT - 8,
          "text-anchor": last ? "end" : "middle",
        });
        label.textContent = this.runs[position].commitAbbrev;
        chart.append(label);
      }

      this.crosshair = svg("line", {
        class: "perf-crosshair",
        y1: MARGIN.top,
        y2: MARGIN.top + plotHeight,
        visibility: "hidden",
      });
      chart.append(this.crosshair);

      for (const entry of this.drawn) {
        let path = "";
        let previous = null;
        for (const point of entry.points) {
          path +=
            (previous !== null && point.x === previous + 1 ? "L" : "M") +
            x(point.x).toFixed(1) +
            " " +
            y(point.value).toFixed(1);
          previous = point.x;
        }
        const line = svg("path", { class: "perf-line", d: path });
        line.style.stroke = seriesColor(entry.slot);
        chart.append(line);
        const marked =
          count <= MARKERS_UP_TO ? entry.points : entry.points.slice(entry.points.length - 1);
        for (const point of marked) {
          chart.append(this.marker(entry, x(point.x), y(point.value)));
        }
      }

      for (const label of endLabels || []) {
        const text = svg("text", {
          class: "perf-end-label",
          x: x(label.x) + 8,
          y: label.y + 4,
        });
        text.textContent = label.text;
        chart.append(text);
      }

      this.hoverMarkers = svg("g");
      chart.append(this.hoverMarkers);
      this.container.replaceChildren(chart, this.tooltip);
      if (this.active !== undefined) this.show(this.active);
    }

    /** Direct labels for up to four series, dropped when they would collide. */
    endLabels(y) {
      if (this.drawn.length < 2 || this.drawn.length > 4) return null;
      const labels = this.drawn.map((entry) => {
        const last = entry.points[entry.points.length - 1];
        return { text: entry.label, x: last.x, y: y(last.value) };
      });
      const sorted = [...labels].sort((a, b) => a.y - b.y);
      for (let index = 1; index < sorted.length; index++) {
        if (sorted[index].y - sorted[index - 1].y < 12) return null;
      }
      return labels;
    }

    marker(entry, cx, cy) {
      const marker = svg("circle", { class: "perf-marker", cx, cy, r: 4 });
      marker.style.fill = seriesColor(entry.slot);
      return marker;
    }

    bindInteraction() {
      // the chart is redrawn on every width change, so its user units are CSS pixels
      const position = (event) => {
        const offset = event.clientX - this.container.getBoundingClientRect().left - MARGIN.left;
        const count = this.runs.length;
        if (count === 1) return 0;
        const index = Math.round((offset / this.scale.plotWidth) * (count - 1));
        return Math.min(count - 1, Math.max(0, index));
      };
      this.container.addEventListener("pointermove", (event) => this.show(position(event)));
      this.container.addEventListener("pointerleave", () => {
        if (document.activeElement !== this.container) this.hide();
      });
      this.container.addEventListener("click", (event) => this.open(position(event)));
      this.container.addEventListener("focus", () =>
        this.show(this.active === undefined ? this.runs.length - 1 : this.active),
      );
      this.container.addEventListener("blur", () => this.hide());
      this.container.addEventListener("keydown", (event) => {
        const last = this.runs.length - 1;
        const current = this.active === undefined ? last : this.active;
        const next = {
          ArrowLeft: current - 1,
          ArrowRight: current + 1,
          Home: 0,
          End: last,
        }[event.key];
        if (next !== undefined) {
          event.preventDefault();
          this.show(Math.min(last, Math.max(0, next)));
        } else if (event.key === "Enter") {
          this.open(current);
        }
      });
    }

    show(position) {
      this.active = position;
      const { x, y } = this.scale;
      const cx = x(position);
      this.crosshair.setAttribute("x1", cx);
      this.crosshair.setAttribute("x2", cx);
      this.crosshair.setAttribute("visibility", "visible");

      const run = this.runs[position];
      const header = el(
        "div",
        "perf-tooltip-header",
        run.commitAbbrev + " · " + formatDate(run.commitTimestamp),
      );
      const rows = [];
      this.hoverMarkers.replaceChildren();
      for (const entry of this.drawn) {
        const point = entry.points.find((candidate) => candidate.x === position);
        if (!point) continue;
        this.hoverMarkers.append(this.marker(entry, cx, y(point.value)));
        const row = el("div", "perf-tooltip-row");
        const key = el("span", "perf-key");
        key.style.background = seriesColor(entry.slot);
        row.append(
          key,
          el("strong", null, formatMeasurement(point, this.chart.unit)),
          el("span", null, this.drawn.length > 1 ? entry.label : ""),
        );
        rows.push(row);
      }
      if (rows.length === 0) rows.push(el("div", "perf-tooltip-row", "No result for this run"));
      this.tooltip.replaceChildren(header, ...rows);
      this.tooltip.hidden = false;

      const width = this.container.clientWidth;
      const tooltipWidth = this.tooltip.offsetWidth;
      const left = cx + 12 + tooltipWidth > width ? cx - 12 - tooltipWidth : cx + 12;
      this.tooltip.style.left = Math.max(0, left) + "px";
    }

    hide() {
      this.active = undefined;
      this.crosshair.setAttribute("visibility", "hidden");
      this.hoverMarkers.replaceChildren();
      this.tooltip.hidden = true;
    }

    commitUrl(run) {
      return this.repositoryUrl && COMMIT.test(run.commit)
        ? this.repositoryUrl + "/commit/" + run.commit
        : null;
    }

    open(position) {
      const url = this.commitUrl(this.runs[position]);
      if (url) window.open(url, "_blank", "noopener");
    }

    createTable() {
      const details = el("details");
      details.append(el("summary", null, "Data table"));
      const wrapper = el("div", "perf-table-wrapper");
      const table = el("table", "perf-table");
      const head = el("tr");
      head.append(el("th", null, "Commit"), el("th", null, "Date"));
      this.series.forEach((entry) => head.append(el("th", null, entry.label)));
      const header = el("thead");
      header.append(head);
      const body = el("tbody");
      for (let position = this.runs.length - 1; position >= 0; position--) {
        const cells = this.series.map((entry) =>
          entry.points.find((point) => point.x === position),
        );
        if (cells.every((cell) => !cell)) continue;
        const run = this.runs[position];
        const row = el("tr");
        const commit = el("td");
        const url = this.commitUrl(run);
        if (url) {
          const link = el("a", null, run.commitAbbrev);
          link.href = url;
          commit.append(link);
        } else {
          commit.textContent = run.commitAbbrev;
        }
        row.append(commit, el("td", null, formatDate(run.commitTimestamp)));
        cells.forEach((cell) =>
          row.append(el("td", null, cell ? formatMeasurement(cell, this.chart.unit) : "–")),
        );
        body.append(row);
      }
      table.append(header, body);
      wrapper.append(table);
      details.append(wrapper);
      return details;
    }
  }

  async function load(root) {
    const status = root.querySelector(".perf-status");
    let history;
    try {
      const response = await fetch(root.dataset.resultsUrl, { cache: "no-cache" });
      if (response.status === 404) {
        status.textContent =
          "No results have been published yet, they appear after the first run of the" +
          " performance tests on main.";
        return;
      }
      if (!response.ok) throw new Error("HTTP " + response.status);
      history = await response.json();
    } catch (error) {
      status.textContent = "Could not load the performance results (" + error.message + ").";
      return;
    }
    if (!history.runs || history.runs.length === 0) {
      status.textContent = "No results have been published yet.";
      return;
    }
    new Dashboard(root, history).render();
  }

  document.addEventListener("DOMContentLoaded", () => {
    const root = document.getElementById("performance-charts");
    if (root) load(root);
  });
})();
