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

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.ReconcileResult;
import io.javaoperatorsdk.operator.processing.dependent.workflow.BaseWorkflowResult.DetailBuilder;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

@SuppressWarnings({"rawtypes", "unchecked"})
class WorkflowResultMonitorTest extends AbstractWorkflowExecutorTest {

  private final Context<TestCustomResource> mockContext = spy(Context.class);
  private final ExecutorService executorService = Executors.newCachedThreadPool();
  private final Set<String> accessed = ConcurrentHashMap.newKeySet();
  private final Set<String> accessedWithoutMonitor = ConcurrentHashMap.newKeySet();

  private final TestDeleterDependent deleter1 = new TestDeleterDependent("DELETER_1");
  private final TestDeleterDependent deleter2 = new TestDeleterDependent("DELETER_2");

  @BeforeEach
  void setup() {
    when(mockContext.getWorkflowExecutorService()).thenReturn(executorService);
  }

  @AfterEach
  void tearDown() {
    executorService.shutdownNow();
  }

  @Test
  void reconcileAccessesResultsUnderMonitor() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(metCondition)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .buildAsDefaultWorkflow();

    var result = reconcileExecutor(workflow).reconcile();

    assertThat(result.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
    assertThat(accessed)
        .contains(
            "withReconcileResult",
            "markAsVisited",
            "getConditionResult",
            "isVisited",
            "isReady",
            "hasError");
    assertThat(accessedWithoutMonitor).isEmpty();
  }

  @Test
  void reconcileDeleteAccessesResultsUnderMonitor() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(deleter1)
            .withReconcilePrecondition(notMetCondition)
            .withDeletePostcondition(metCondition)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(deleter1)
            .buildAsDefaultWorkflow();

    var result = reconcileExecutor(workflow).reconcile();

    assertThat(result.getErroredDependents()).isEmpty();
    assertThat(executionHistory)
        .anyMatch(r -> r.getDependentResource() == deleter1 && r.isDeleted());
    assertThat(accessed)
        .contains(
            "markForDelete",
            "isMarkedForDelete",
            "markAsVisited",
            "getConditionResult",
            "hasPostDeleteConditionNotMet");
    assertThat(accessedWithoutMonitor).isEmpty();
  }

  @Test
  void cleanupAccessesResultsUnderMonitor() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(deleter1)
            .addDependentResourceAndConfigure(deleter2)
            .dependsOn(deleter1)
            .withDeletePostcondition(metCondition)
            .buildAsDefaultWorkflow();

    var result = cleanupExecutor(workflow).cleanup();

    assertThat(result.getDeleteCalledOnDependents()).containsExactlyInAnyOrder(deleter1, deleter2);
    assertThat(accessed)
        .contains(
            "markAsDeleted",
            "markAsVisited",
            "getConditionResult",
            "isVisited",
            "hasPostDeleteConditionNotMet",
            "hasError");
    assertThat(accessedWithoutMonitor).isEmpty();
  }

  @Test
  void resultFlagIsReadUnderMonitor() {
    var node = new DependentResourceNode<>(dr1);
    var executor = reconcileExecutor(new DefaultWorkflow<>(Set.of(node)));
    executor.createOrGetResultFor(node);

    assertThat(executor.getResultFlagFor(node, builder -> Thread.holdsLock(executor))).isTrue();
  }

  @Test
  void cachedConditionResultIsReadUnderMonitor() {
    var node =
        new DependentResourceNode<>(null, NotMetPolicy.DELETE, null, metCondition, null, dr1);
    var executor = reconcileExecutor(new DefaultWorkflow<>(Set.of(node)));

    assertThat(executor.isConditionMet(node.getReadyPostcondition(), node)).isTrue();
    assertThat(executor.isConditionMet(node.getReadyPostcondition(), node)).isTrue();

    assertThat(accessed).contains("getConditionResult");
    assertThat(accessedWithoutMonitor).isEmpty();
  }

  private WorkflowReconcileExecutor<TestCustomResource> reconcileExecutor(
      DefaultWorkflow<TestCustomResource> workflow) {
    return new WorkflowReconcileExecutor<>(workflow, new TestCustomResource(), mockContext) {
      @Override
      protected DetailBuilder<?> newDetailBuilder() {
        return new MonitorCheckingDetailBuilder<>(this);
      }
    };
  }

  private WorkflowCleanupExecutor<TestCustomResource> cleanupExecutor(
      DefaultWorkflow<TestCustomResource> workflow) {
    return new WorkflowCleanupExecutor<>(workflow, new TestCustomResource(), mockContext) {
      @Override
      protected DetailBuilder<?> newDetailBuilder() {
        return new MonitorCheckingDetailBuilder<>(this);
      }
    };
  }

  private class MonitorCheckingDetailBuilder<R> extends DetailBuilder<R> {

    private final Object monitor;

    private MonitorCheckingDetailBuilder(Object monitor) {
      this.monitor = monitor;
    }

    private void check(String access) {
      accessed.add(access);
      if (!Thread.holdsLock(monitor)) {
        accessedWithoutMonitor.add(access);
      }
    }

    @Override
    DetailBuilder<R> withResultForCondition(
        ConditionWithType conditionWithType, DetailedCondition.Result conditionResult) {
      check("withResultForCondition");
      return super.withResultForCondition(conditionWithType, conditionResult);
    }

    @Override
    DetailBuilder<R> withError(Exception error) {
      check("withError");
      return super.withError(error);
    }

    @Override
    DetailBuilder<R> withReconcileResult(ReconcileResult<R> reconcileResult) {
      check("withReconcileResult");
      return super.withReconcileResult(reconcileResult);
    }

    @Override
    DetailBuilder<R> markAsDeleted() {
      check("markAsDeleted");
      return super.markAsDeleted();
    }

    @Override
    DetailBuilder<R> markAsVisited() {
      check("markAsVisited");
      return super.markAsVisited();
    }

    @Override
    DetailBuilder<R> markForDelete() {
      check("markForDelete");
      return super.markForDelete();
    }

    @Override
    public boolean hasError() {
      check("hasError");
      return super.hasError();
    }

    @Override
    public boolean hasPostDeleteConditionNotMet() {
      check("hasPostDeleteConditionNotMet");
      return super.hasPostDeleteConditionNotMet();
    }

    @Override
    public Optional<DetailedCondition.Result> getConditionResult(Condition.Type conditionType) {
      check("getConditionResult");
      return super.getConditionResult(conditionType);
    }

    @Override
    public boolean isReady() {
      check("isReady");
      return super.isReady();
    }

    @Override
    public boolean isVisited() {
      check("isVisited");
      return super.isVisited();
    }

    @Override
    public boolean isMarkedForDelete() {
      check("isMarkedForDelete");
      return super.isMarkedForDelete();
    }
  }
}
