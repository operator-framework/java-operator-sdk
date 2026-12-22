---
title: Performance
menu: {main: {weight: 4}}
type: performance
---

Results of the performance tests of the SDK, measured on every commit to `main` and `next`.
Every chart shows one test, with a line per measurement:

- **JMH benchmarks** measure hot paths of the core in isolation: event processing, the primary to
  secondary resource index, mapping secondary resources to their primary, matching dependent
  resources with their desired state, cloning the primary resource and executing workflows.
- **In-process tests** run parts of the SDK in a single JVM, without a cluster.
- **End-to-end tests** run an operator against a real cluster (Minikube on a GitHub Actions
  runner).

The tests run on shared GitHub Actions runners, so expect some noise between commits: a single
outlier is not a regression, a step that persists is. Hover a chart or focus it and use the arrow
keys to read the values of a commit, click to open the commit. Pull requests touching the core get
the same benchmarks compared against their base commit in a comment.

See the [performance tests README](https://github.com/operator-framework/java-operator-sdk/tree/main/performance-tests)
for how the tests are run and how the results are stored.
