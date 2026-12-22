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
package io.javaoperatorsdk.operator.processing.dependent.workflow;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.javaoperatorsdk.operator.TestUtils;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.ExecutorServiceManager;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.api.reconciler.dependent.ReconcileResult;
import io.javaoperatorsdk.operator.api.reconciler.dependent.managed.ManagedWorkflowAndDependentResourceContext;
import io.javaoperatorsdk.operator.performance.jmh.Stubs;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

/**
 * Overhead of reconciling a workflow, which runs on every reconciliation of a primary resource with
 * dependent resources. The dependents do nothing, so what is measured is scheduling them on the
 * workflow executor and collecting the results, for dependents that are independent of each other
 * and for dependents that each depend on the previous one.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Benchmark)
@SuppressWarnings({"rawtypes", "unchecked"})
public class WorkflowReconcileBenchmark {

  @Param({"3", "10"})
  private int dependents;

  private ExecutorService executor;
  private Context<TestCustomResource> context;
  private TestCustomResource primary;
  private Workflow<TestCustomResource> independentWorkflow;
  private Workflow<TestCustomResource> chainedWorkflow;

  @Setup
  public void setup() {
    executor =
        ExecutorServiceManager.newBoundedExecutorService(
            ConfigurationService.DEFAULT_WORKFLOW_EXECUTOR_THREAD_NUMBER, false);
    var workflowContext =
        Stubs.of(
            ManagedWorkflowAndDependentResourceContext.class,
            Collections.singletonMap("put", null));
    context =
        Stubs.of(
            Context.class,
            Map.of(
                "getWorkflowExecutorService",
                executor,
                "managedWorkflowAndDependentResourceContext",
                workflowContext));
    primary = TestUtils.testCustomResource();

    var independent = new WorkflowBuilder<TestCustomResource>();
    var chained = new WorkflowBuilder<TestCustomResource>();
    NoOpDependent previous = null;
    for (int i = 0; i < dependents; i++) {
      independent.addDependentResource(new NoOpDependent("independent-" + i));
      var dependent = new NoOpDependent("chained-" + i);
      var node = chained.addDependentResourceAndConfigure(dependent);
      if (previous != null) {
        node.dependsOn(previous);
      }
      previous = dependent;
    }
    independentWorkflow = independent.build();
    chainedWorkflow = chained.build();

    for (var result : new WorkflowReconcileResult[] {independent(), chained()}) {
      if (result.getReconciledDependents().size() != dependents
          || !result.getErroredDependents().isEmpty()) {
        throw new IllegalStateException("Every dependent is expected to be reconciled");
      }
    }
  }

  @TearDown
  public void tearDown() {
    executor.shutdownNow();
  }

  @Benchmark
  public WorkflowReconcileResult independent() {
    return independentWorkflow.reconcile(primary, context);
  }

  @Benchmark
  public WorkflowReconcileResult chained() {
    return chainedWorkflow.reconcile(primary, context);
  }

  private static final class NoOpDependent
      implements DependentResource<ConfigMap, TestCustomResource> {

    private final String name;
    private final ConfigMap resource;

    private NoOpDependent(String name) {
      this.name = name;
      this.resource = new ConfigMapBuilder().withNewMetadata().withName(name).endMetadata().build();
    }

    @Override
    public ReconcileResult<ConfigMap> reconcile(
        TestCustomResource primary, Context<TestCustomResource> context) {
      return ReconcileResult.noOperation(resource);
    }

    @Override
    public Class<ConfigMap> resourceType() {
      return ConfigMap.class;
    }

    @Override
    public String name() {
      return name;
    }
  }
}
