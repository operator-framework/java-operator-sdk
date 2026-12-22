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

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.AggregatedOperatorException;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.api.reconciler.dependent.ReconcileResult;
import io.javaoperatorsdk.operator.api.reconciler.dependent.managed.ManagedWorkflowAndDependentResourceContext;
import io.javaoperatorsdk.operator.processing.event.EventSourceRetriever;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static io.javaoperatorsdk.operator.processing.dependent.workflow.ExecutionAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkflowReconcileExecutorTest extends AbstractWorkflowExecutorTest {
  private static final Logger log = LoggerFactory.getLogger(WorkflowReconcileExecutorTest.class);

  @SuppressWarnings("unchecked")
  Context<TestCustomResource> mockContext = spy(Context.class);

  ExecutorService executorService = Executors.newCachedThreadPool();
  EventSourceRetriever<TestCustomResource> eventSourceRetriever = mock();

  TestDependent dr3 = new TestDependent("DR_3");
  TestDependent dr4 = new TestDependent("DR_4");

  @BeforeEach
  void setup(TestInfo testInfo) {
    log.debug("==> Starting test {}", testInfo.getDisplayName());
    when(mockContext.managedWorkflowAndDependentResourceContext())
        .thenReturn(mock(ManagedWorkflowAndDependentResourceContext.class));
    when(mockContext.getWorkflowExecutorService()).thenReturn(executorService);
    when(mockContext.eventSourceRetriever()).thenReturn(eventSourceRetriever);
  }

  @Test
  void reconcileTopLevelResources() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResource(dr2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1, dr2);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
  }

  @Test
  void reconciliationWithSimpleDependsOn() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).reconciledInOrder(dr1, dr2);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void reconciliationWithTwoTheDependsOns() {

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).reconciledInOrder(dr1, dr2).reconciledInOrder(dr1, dr3);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2, dr3);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void diamondShareWorkflowReconcile() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr4)
            .dependsOn(dr3)
            .dependsOn(dr2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).reconciledInOrder(dr1, dr2, dr4).reconciledInOrder(dr1, dr3, dr4);

    Assertions.assertThat(res.getReconciledDependents())
        .containsExactlyInAnyOrder(dr1, dr2, dr3, dr4);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void exceptionHandlingSimpleCases() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(drError)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThrows(AggregatedOperatorException.class, res::throwAggregateExceptionIfErrorsPresent);

    assertThat(executionHistory).reconciled(drError);
    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(drError);
    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void dependentsOnErroredResourceNotReconciled() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drError)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(drError)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);
    assertThrows(AggregatedOperatorException.class, res::throwAggregateExceptionIfErrorsPresent);

    assertThat(executionHistory).reconciled(dr1, drError).notReconciled(dr2);
    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(drError);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void oneBranchErrorsOtherCompletes() {

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drError)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr2)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);
    assertThrows(AggregatedOperatorException.class, res::throwAggregateExceptionIfErrorsPresent);

    assertThat(executionHistory).reconciledInOrder(dr1, dr2, dr3).reconciledInOrder(dr1, drError);
    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(drError);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2, dr3);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void onlyOneDependsOnErroredResourceNotReconciled() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResource(drError)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(drError, dr1)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);
    assertThrows(AggregatedOperatorException.class, res::throwAggregateExceptionIfErrorsPresent);

    assertThat(executionHistory).notReconciled(dr2);
    Assertions.assertThat(res.getErroredDependents()).containsKey(drError);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void simpleReconcileCondition() {
    final var result = "Some error message";
    final var unmetWithResult =
        new DetailedCondition<ConfigMap, TestCustomResource, String>() {
          @Override
          public Result<String> detailedIsMet(
              DependentResource<ConfigMap, TestCustomResource> dependentResource,
              TestCustomResource primary,
              Context<TestCustomResource> context) {
            return Result.withResult(false, result);
          }
        };

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReconcilePrecondition(unmetWithResult)
            .addDependentResourceAndConfigure(dr2)
            .withReconcilePrecondition(metCondition)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).notReconciled(dr1).reconciled(dr2).deleted(drDeleter);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr2);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
    res.getDependentConditionResult(dr1, Condition.Type.RECONCILE, String.class)
        .ifPresentOrElse(s -> assertEquals(result, s), org.junit.jupiter.api.Assertions::fail);
  }

  @Test
  void retainedIfReconcilePreconditionNotMetWithRetainPolicy() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1).notReconciled(drDeleter);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr1);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactly(drDeleter);
    Assertions.assertThat(res.allDependentResourcesReady()).isFalse();
  }

  @Test
  void readyPostconditionOfRetainedIsNotEvaluated() {
    var readyEvaluated = new AtomicBoolean(false);
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .withReadyPostcondition(
                (dependentResource, primary, context) -> {
                  readyEvaluated.set(true);
                  return true;
                })
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertFalse(readyEvaluated.get());
    assertThat(executionHistory).notReconciled(drDeleter);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactly(drDeleter);
    Assertions.assertThat(
            res.getDependentConditionResult(drDeleter, Condition.Type.READY, Object.class))
        .isEmpty();
  }

  @Test
  void dependentsOfRetainedAreNeitherReconciledNorDeleted() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var drDeleter3 = new TestDeleterDependent("DR_DELETER_3");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr1)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1).notReconciled(drDeleter, drDeleter2, drDeleter3);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr1);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
  }

  @Test
  void dependentOnRetainedAndOnDeletedIsDeleted() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var drDeleter3 = new TestDeleterDependent("DR_DELETER_3");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .addDependentResourceAndConfigure(drDeleter2)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter, drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .notReconciled(drDeleter)
        .deleted(drDeleter3, drDeleter2)
        .reconciledInOrder(drDeleter3, drDeleter2);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
  }

  @Test
  void reconcilePreconditionWithoutPolicyResetsPolicyToDelete() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .withReconcilePrecondition(notMetCondition)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).deleted(drDeleter);
    Assertions.assertThat(res.getRetainedDependents()).isEmpty();
  }

  @Test
  void retainPolicyWithoutReconcilePreconditionReconcilesNormally() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(null, NotMetPolicy.RETAIN)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(drDeleter);
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(drDeleter);
    Assertions.assertThat(res.getRetainedDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  @Timeout(10)
  void dependentOnRetainedAndOnReconciledIsNotReconciled() {
    var retainedFinished = new CountDownLatch(1);
    var signalingExecutor =
        new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
          @Override
          protected void afterExecute(Runnable r, Throwable t) {
            retainedFinished.countDown();
          }
        };
    when(mockContext.getWorkflowExecutorService()).thenReturn(signalingExecutor);
    var slowDependent =
        new TestDependent("SLOW") {
          @Override
          public ReconcileResult<ConfigMap> reconcile(
              TestCustomResource primary, Context<TestCustomResource> context) {
            try {
              if (!retainedFinished.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the retained dependent never finished");
              }
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new IllegalStateException(e);
            }
            return super.reconcile(primary, context);
          }
        };
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(slowDependent)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(slowDependent, drDeleter)
            .build();

    try {
      var res = workflow.reconcile(new TestCustomResource(), mockContext);

      assertThat(executionHistory).reconciled(slowDependent).notReconciled(drDeleter, dr2);
      Assertions.assertThat(res.getReconciledDependents()).containsExactly(slowDependent);
      Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
    } finally {
      signalingExecutor.shutdownNow();
    }
  }

  @Test
  void notMetPolicyFromConditionResultOverridesConfiguredPolicy() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    final var retainDetail = "paused";
    var retainingCondition =
        new DetailedCondition<ConfigMap, TestCustomResource, String>() {
          @Override
          public Result<String> detailedIsMet(
              DependentResource<ConfigMap, TestCustomResource> dependentResource,
              TestCustomResource primary,
              Context<TestCustomResource> context) {
            return Result.notMet(retainDetail, NotMetPolicy.RETAIN);
          }
        };
    var deletingCondition =
        new DetailedCondition<ConfigMap, TestCustomResource, String>() {
          @Override
          public Result<String> detailedIsMet(
              DependentResource<ConfigMap, TestCustomResource> dependentResource,
              TestCustomResource primary,
              Context<TestCustomResource> context) {
            return Result.notMet("disabled", NotMetPolicy.DELETE);
          }
        };

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(retainingCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .withReconcilePrecondition(deletingCondition, NotMetPolicy.RETAIN)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).notReconciled(drDeleter).deleted(drDeleter2);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
    Assertions.assertThat(
            res.getDependentConditionResult(drDeleter, Condition.Type.RECONCILE, String.class))
        .contains(retainDetail);
  }

  @Test
  void retainPolicyDoesNotPreventDeleteCascadingFromDependsOn() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .reconciledInOrder(drDeleter2, drDeleter)
        .deleted(drDeleter2, drDeleter);
    Assertions.assertThat(res.getRetainedDependents()).isEmpty();
  }

  @Test
  @Timeout(10)
  void afterReconciledAfterUpstreamReconciled() {
    var downstreamStarted = new CountDownLatch(1);
    var overlapped = new AtomicBoolean();
    var upstream = upstreamDetectingOverlap("UPSTREAM", downstreamStarted, overlapped);
    var downstream = downstreamSignalingStart("DOWNSTREAM", downstreamStarted);
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(upstream)
            .addDependentResourceAndConfigure(downstream)
            .after(upstream)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertFalse(overlapped.get(), "downstream started while its upstream was still reconciling");
    assertThat(executionHistory).reconciledInOrder(upstream, downstream);
    Assertions.assertThat(res.getReconciledDependents())
        .containsExactlyInAnyOrder(upstream, downstream);
  }

  @Test
  void afterReconciledIfUpstreamPreconditionNotMet() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(dr1)
            .after(drDeleter)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .deleted(drDeleter)
        .reconciled(dr1)
        .reconciledInOrder(drDeleter, dr1);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr1);
  }

  @Test
  void afterReconciledIfUpstreamRetained() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition, NotMetPolicy.RETAIN)
            .addDependentResourceAndConfigure(dr1)
            .after(drDeleter)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).notReconciled(drDeleter).reconciled(dr1);
    Assertions.assertThat(res.getRetainedDependents()).containsExactly(drDeleter);
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr1);
  }

  @Test
  void afterReconciledIfUpstreamNotActivated() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .addDependentResourceAndConfigure(dr2)
            .after(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).notReconciled(dr1).reconciled(dr2);
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr2);
  }

  @Test
  void afterDoesNotWaitForUpstreamReady() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(notMetCondition)
            .addDependentResourceAndConfigure(dr2)
            .after(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciledInOrder(dr1, dr2).notReconciled(drDeleter);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactly(dr1);
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
  }

  @Test
  void afterNotReconciledIfUpstreamErrored() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(drError)
            .addDependentResourceAndConfigure(dr1)
            .after(drError)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(drError).notReconciled(dr1);
    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(drError);
    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
  }

  @Test
  @Timeout(10)
  void afterReconciledOnceAllUpstreamsProcessed() {
    var downstreamStarted = new CountDownLatch(1);
    var overlapped = new AtomicBoolean();
    var slowUpstream = upstreamDetectingOverlap("SLOW_UPSTREAM", downstreamStarted, overlapped);
    var downstream = downstreamSignalingStart("DOWNSTREAM", downstreamStarted);
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResource(slowUpstream)
            .addDependentResourceAndConfigure(downstream)
            .after(drDeleter, slowUpstream)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertFalse(overlapped.get(), "downstream started before all its upstreams were processed");
    assertThat(executionHistory)
        .deleted(drDeleter)
        .reconciledInOrder(drDeleter, downstream)
        .reconciledInOrder(slowUpstream, downstream);
    Assertions.assertThat(res.getReconciledDependents())
        .containsExactlyInAnyOrder(slowUpstream, downstream);
  }

  private TestDependent upstreamDetectingOverlap(
      String name, CountDownLatch downstreamStarted, AtomicBoolean overlapped) {
    return new TestDependent(name) {
      @Override
      public ReconcileResult<ConfigMap> reconcile(
          TestCustomResource primary, Context<TestCustomResource> context) {
        try {
          overlapped.set(downstreamStarted.await(200, TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
        return super.reconcile(primary, context);
      }
    };
  }

  private TestDependent downstreamSignalingStart(String name, CountDownLatch downstreamStarted) {
    return new TestDependent(name) {
      @Override
      public ReconcileResult<ConfigMap> reconcile(
          TestCustomResource primary, Context<TestCustomResource> context) {
        downstreamStarted.countDown();
        return super.reconcile(primary, context);
      }
    };
  }

  @Test
  @Timeout(10)
  void afterNotReconciledWhileUpstreamDeletePostconditionNotMet() {
    var upstreamDeleteFinished = new CountDownLatch(2);
    var signalingExecutor =
        new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
          @Override
          protected void afterExecute(Runnable r, Throwable t) {
            upstreamDeleteFinished.countDown();
          }
        };
    when(mockContext.getWorkflowExecutorService()).thenReturn(signalingExecutor);
    var slowDependent =
        new TestDependent("SLOW") {
          @Override
          public ReconcileResult<ConfigMap> reconcile(
              TestCustomResource primary, Context<TestCustomResource> context) {
            try {
              if (!upstreamDeleteFinished.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the upstream delete never finished");
              }
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new IllegalStateException(e);
            }
            return super.reconcile(primary, context);
          }
        };
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(slowDependent)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .withDeletePostcondition(notMetCondition)
            .addDependentResourceAndConfigure(dr2)
            .after(drDeleter, slowDependent)
            .build();

    try {
      var res = workflow.reconcile(new TestCustomResource(), mockContext);

      assertThat(executionHistory)
          .deleted(drDeleter)
          .reconciled(slowDependent)
          .reconciledInOrder(drDeleter, slowDependent)
          .notReconciled(dr2);
      Assertions.assertThat(res.getErroredDependents()).isEmpty();
      Assertions.assertThat(res.getReconciledDependents()).containsExactly(slowDependent);
    } finally {
      signalingExecutor.shutdownNow();
    }
  }

  @Test
  void afterDependentNotDeletedByCascade() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(dr1)
            .after(drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .deleted(drDeleter2, drDeleter)
        .reconciled(dr1)
        .reconciledInOrder(drDeleter2, drDeleter)
        .reconciledInOrder(drDeleter2, dr1);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactly(dr1);
  }

  @Test
  void deletedInReverseOrderOfAfter() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var slowDeleter =
        new TestDeleterDependent("SLOW_DELETER") {
          @Override
          public void delete(TestCustomResource primary, Context<TestCustomResource> context) {
            try {
              Thread.sleep(200);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            super.delete(primary, context);
          }
        };
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(slowDeleter)
            .dependsOn(drDeleter)
            .after(drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .deleted(slowDeleter, drDeleter2, drDeleter)
        .reconciledInOrder(slowDeleter, drDeleter2, drDeleter);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  void afterOrderNotReversedWhenDeletedThroughDifferentPreconditions() {
    var drDeleterY = new TestDeleterDependent("DR_DELETER_Y");
    var drA = new TestDeleterDependent("DR_A");
    var drB = new TestDeleterDependent("DR_B");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drA)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleterY)
            .withReconcilePrecondition(notMetCondition)
            .after(drA)
            .addDependentResourceAndConfigure(drB)
            .dependsOn(drDeleterY)
            .after(drA)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .deleted(drA, drB, drDeleter, drDeleterY)
        .reconciledInOrder(drA, drB, drDeleterY);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  void ownPreconditionsNotMetDeletedInAfterOrder() {
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .withReconcilePrecondition(notMetCondition)
            .after(drDeleter)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .deleted(drDeleter, drDeleter2)
        .reconciledInOrder(drDeleter, drDeleter2);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  void cannotBothDependOnAndBeAfterTheSameDependent() {
    var builder =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1);

    assertThrows(IllegalStateException.class, () -> builder.after(dr1));
  }

  @Test
  void triangleOnceConditionNotMet() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciledInOrder(dr1, dr2).deleted(drDeleter);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void reconcileConditionTransitiveDelete() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr2)
            .withReconcilePrecondition(metCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .withReconcilePrecondition(metCondition)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).notReconciled(dr2);
    assertThat(executionHistory).reconciledInOrder(dr1, drDeleter2, drDeleter);
    assertThat(executionHistory).deleted(drDeleter2, drDeleter);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void reconcileConditionAlsoErrorDependsOn() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(drError)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drError, drDeleter)
            .withReconcilePrecondition(metCondition)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);
    assertThrows(AggregatedOperatorException.class, res::throwAggregateExceptionIfErrorsPresent);

    assertThat(executionHistory).deleted(drDeleter2, drDeleter).reconciled(drError);

    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(drError);
    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void oneDependsOnConditionNotMet() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr1, dr2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();

    assertThat(executionHistory).deleted(drDeleter).notReconciled(dr2).reconciled(dr1);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void deletedIfReconcileConditionNotMet() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr1)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(dr1, drDeleter)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .reconciledInOrder(dr1, drDeleter2, drDeleter)
        .deleted(drDeleter2, drDeleter);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void deleteDoneInReverseOrder() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    TestDeleterDependent drDeleter3 = new TestDeleterDependent("DR_DELETER_3");
    TestDeleterDependent drDeleter4 = new TestDeleterDependent("DR_DELETER_4");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleter4)
            .dependsOn(drDeleter3)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .reconciledInOrder(dr1, drDeleter4, drDeleter3, drDeleter)
        .reconciledInOrder(dr1, drDeleter2, drDeleter)
        .deleted(drDeleter, drDeleter2, drDeleter3, drDeleter4);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void diamondDeleteWithPostConditionInMiddle() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    TestDeleterDependent drDeleter3 = new TestDeleterDependent("DR_DELETER_3");
    TestDeleterDependent drDeleter4 = new TestDeleterDependent("DR_DELETER_4");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter)
            .withDeletePostcondition(this.notMetCondition)
            .addDependentResourceAndConfigure(drDeleter4)
            .dependsOn(drDeleter3, drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .notReconciled(drDeleter)
        .reconciledInOrder(drDeleter4, drDeleter2)
        .reconciledInOrder(drDeleter4, drDeleter3);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void diamondDeleteErrorInMiddle() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    TestDeleterDependent drDeleter3 = new TestDeleterDependent("DR_DELETER_3");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(errorDD)
            .dependsOn(drDeleter)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(errorDD, drDeleter2)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .notReconciled(drDeleter, drError)
        .reconciledInOrder(drDeleter3, drDeleter2);

    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(errorDD);
    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void readyConditionTrivialCase() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(metCondition)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciledInOrder(dr1, dr2);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  void readyConditionNotMetTrivialCase() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(notMetCondition)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1).notReconciled(dr2);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactlyInAnyOrder(dr1);
  }

  @Test
  void readyConditionNotMetInOneParent() {

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(notMetCondition)
            .addDependentResource(dr2)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1, dr2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1, dr2).notReconciled(dr3);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactlyInAnyOrder(dr1);
  }

  @Test
  void diamondShareWithReadyCondition() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .withReadyPostcondition(notMetCondition)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr4)
            .dependsOn(dr2, dr3)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory)
        .reconciledInOrder(dr1, dr2)
        .reconciledInOrder(dr1, dr3)
        .notReconciled(dr4);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).containsExactlyInAnyOrder(dr1, dr2, dr3);
    Assertions.assertThat(res.getNotReadyDependents()).containsExactlyInAnyOrder(dr2);
  }

  @Test
  void garbageCollectedResourceIsDeletedIfReconcilePreconditionDoesNotHold() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(gcDeleter)
            .withReconcilePrecondition(notMetCondition)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).deleted(gcDeleter);
  }

  @Test
  void garbageCollectedDeepResourceIsDeletedIfReconcilePreconditionDoesNotHold() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(gcDeleter)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    assertThat(executionHistory).deleted(gcDeleter);
  }

  @Test
  void notReconciledIfActivationConditionNotMet() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .addDependentResource(dr2)
            .build();
    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr2).notReconciled(dr1);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).contains(dr2);
  }

  @Test
  void dependentsOnANonActiveDependentNotReconciled() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .addDependentResource(dr2)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .build();
    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr2).notReconciled(dr1, dr3);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
    Assertions.assertThat(res.getReconciledDependents()).contains(dr2);
  }

  @Test
  void readyConditionNotCheckedOnNonActiveDependent() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .withReadyPostcondition(notMetCondition)
            .addDependentResource(dr2)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getNotReadyDependents()).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void reconcilePreconditionNotCheckedOnNonActiveDependent() {
    var precondition = mock(Condition.class);

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .withReconcilePrecondition(precondition)
            .build();

    workflow.reconcile(new TestCustomResource(), mockContext);

    verify(precondition, never()).isMet(any(), any(), any());
  }

  @Test
  void deletesDependentsOfNonActiveDependentButNotTheNonActive() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    TestDeleterDependent drDeleter3 = new TestDeleterDependent("DR_DELETER_3");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .withActivationCondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getReconciledDependents()).isEmpty();
    assertThat(executionHistory).deleted(drDeleter, drDeleter3).notReconciled(dr1, drDeleter2);
  }

  @Test
  @Timeout(10)
  void deleteScheduledByUnmetPreconditionFinishesBeforeReconcileReturns() {
    // the delete is scheduled from the completion hook, while the monitor is still held
    var deleteFinished = new AtomicBoolean(false);
    var slowDeleter =
        new TestDeleterDependent("SLOW_DELETER") {
          @Override
          public void delete(TestCustomResource primary, Context<TestCustomResource> context) {
            try {
              Thread.sleep(200);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            deleteFinished.set(true);
            super.delete(primary, context);
          }
        };

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(slowDeleter)
            .withReconcilePrecondition(notMetCondition)
            .build();

    workflow.reconcile(new TestCustomResource(), mockContext);

    assertTrue(deleteFinished.get(), "reconcile() returned while the delete was still running");
  }

  @Test
  @Timeout(10)
  void deletedIfReconcilePreconditionNotMetWhileAnotherDeleteCascadeIsRunning() {
    // the shared dependent's cascade reaches this one while it is still evaluating its precondition
    var sharedDependentDeleted = new CountDownLatch(1);
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var drDeleter3 =
        new TestDeleterDependent("DR_DELETER_3") {
          @Override
          public void delete(TestCustomResource primary, Context<TestCustomResource> context) {
            super.delete(primary, context);
            sharedDependentDeleted.countDown();
          }
        };
    Condition<?, TestCustomResource> blockedNotMetCondition =
        (dependentResource, primary, context) -> {
          try {
            if (!sharedDependentDeleted.await(5, TimeUnit.SECONDS)) {
              throw new IllegalStateException("the shared dependent was never deleted");
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
          }
          return false;
        };

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .withReconcilePrecondition(blockedNotMetCondition)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter, drDeleter2)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).deleted(drDeleter3, drDeleter, drDeleter2);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  @Timeout(10)
  void deletesWholeSubtreeOfReconcilePreconditionNotMetAfterOverlappingCascadeFinished() {
    // the first cascade, including the shared dependent, is deleted before the second one starts
    var firstCascadeDeleted = new CountDownLatch(1);
    var firstDeleter =
        new TestDeleterDependent("FIRST_DELETER") {
          @Override
          public void delete(TestCustomResource primary, Context<TestCustomResource> context) {
            super.delete(primary, context);
            firstCascadeDeleted.countDown();
          }
        };
    var drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var drDeleter3 = new TestDeleterDependent("DR_DELETER_3");
    var sharedDeleter = new TestDeleterDependent("SHARED_DELETER");
    Condition<?, TestCustomResource> blockedNotMetCondition =
        (dependentResource, primary, context) -> {
          try {
            if (!firstCascadeDeleted.await(5, TimeUnit.SECONDS)) {
              throw new IllegalStateException("the first cascade was never deleted");
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
          }
          return false;
        };

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(firstDeleter)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter2)
            .withReconcilePrecondition(blockedNotMetCondition)
            .addDependentResourceAndConfigure(drDeleter3)
            .dependsOn(drDeleter2)
            .addDependentResourceAndConfigure(sharedDeleter)
            .dependsOn(drDeleter3, firstDeleter)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory)
        .reconciledInOrder(sharedDeleter, firstDeleter)
        .reconciledInOrder(sharedDeleter, drDeleter3, drDeleter2)
        .deleted(firstDeleter, drDeleter2, drDeleter3, sharedDeleter);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  @Timeout(10)
  void completesIfSchedulingDeleteForUnmetPreconditionIsRejected() {
    // the delete is scheduled from a hook that already runs in the node executor's finally block
    ExecutorService rejectingSecondSubmit = mock();
    when(rejectingSecondSubmit.submit(any(Runnable.class)))
        .thenAnswer(invocation -> executorService.submit((Runnable) invocation.getArgument(0)))
        .thenThrow(new RejectedExecutionException("executor is shut down"));
    when(mockContext.getWorkflowExecutorService()).thenReturn(rejectingSecondSubmit);

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withReconcilePrecondition(notMetCondition)
            .build();

    var exception =
        assertThrows(
            AggregatedOperatorException.class,
            () -> workflow.reconcile(new TestCustomResource(), mockContext));

    Assertions.assertThat(exception.getAggregatedExceptions())
        .containsOnlyKeys(drDeleter.name())
        .extractingByKey(drDeleter.name())
        .isInstanceOf(RejectedExecutionException.class);
  }

  @Test
  @Timeout(10)
  void activationConditionsEvaluatedConcurrently() {
    // they can only meet at the barrier if neither of them holds the executor's monitor
    var rendezvousCondition = rendezvousCondition(new CyclicBarrier(2));

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(rendezvousCondition)
            .addDependentResourceAndConfigure(dr2)
            .withActivationCondition(rendezvousCondition)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).reconciled(dr1, dr2);
    Assertions.assertThat(res.getErroredDependents()).isEmpty();
  }

  @Test
  void activationConditionErrorAttributedToItsOwnDependent() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .withActivationCondition(throwingCondition())
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr1)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(dr2);
    assertThat(executionHistory).reconciled(dr1, dr3).notReconciled(dr2);
  }

  @Test
  void activationConditionErrorOnTopLevelDependentDoesNotStopOthers() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(throwingCondition())
            .addDependentResource(dr2)
            .withThrowExceptionFurther(false)
            .build();

    var res = workflow.reconcile(new TestCustomResource(), mockContext);

    Assertions.assertThat(res.getErroredDependents()).containsOnlyKeys(dr1);
    assertThat(executionHistory).reconciled(dr2).notReconciled(dr1);
  }

  @Test
  @SuppressWarnings("unchecked")
  void activationConditionOnlyCalledOnceOnDeleteDependents() {
    TestDeleterDependent drDeleter2 = new TestDeleterDependent("DR_DELETER_2");
    var condition = mock(Condition.class);
    when(condition.isMet(any(), any(), any())).thenReturn(false);

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(drDeleter)
            .withActivationCondition(condition)
            .addDependentResourceAndConfigure(drDeleter2)
            .dependsOn(drDeleter)
            .build();

    workflow.reconcile(new TestCustomResource(), mockContext);

    assertThat(executionHistory).deleted(drDeleter2);
    verify(condition, times(1)).isMet(any(), any(), any());
  }

  @Test
  void activationConditionEventSourceRegistrationWithParentWithFalsePrecondition() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReconcilePrecondition(notMetCondition)
            .addDependentResourceAndConfigure(drDeleter)
            .withActivationCondition(notMetCondition)
            .dependsOn(dr1)
            .build();

    workflow.reconcile(new TestCustomResource(), mockContext);
    assertThat(executionHistory).notReconciled(dr1, drDeleter);
    verify(eventSourceRetriever, never()).dynamicallyRegisterEventSource(any());
    verify(eventSourceRetriever, times(1)).dynamicallyDeRegisterEventSource(any());
  }

  @Test
  void activationConditionEventSourceRegistration() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .addDependentResourceAndConfigure(drDeleter)
            .withActivationCondition(notMetCondition)
            .dependsOn(dr1)
            .build();

    workflow.reconcile(new TestCustomResource(), mockContext);
    assertThat(executionHistory).reconciled(dr1).notReconciled(drDeleter);
    verify(eventSourceRetriever, never()).dynamicallyRegisterEventSource(any());
    verify(eventSourceRetriever, atLeast(1)).dynamicallyDeRegisterEventSource(any());
  }

  @Test
  void oneDependentWithActivationCondition() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withActivationCondition(notMetCondition)
            .build();
    workflow.reconcile(new TestCustomResource(), mockContext);
    assertThat(executionHistory).notReconciled(dr1);
  }

  @Test
  void resultFromReadyConditionShouldBeAvailableIfExisting() {
    final var result = Integer.valueOf(42);
    final var resultCondition =
        new DetailedCondition<>() {
          @Override
          public Result<Object> detailedIsMet(
              DependentResource<Object, HasMetadata> dependentResource,
              HasMetadata primary,
              Context<HasMetadata> context) {
            return new Result<>() {
              @Override
              public Object getDetail() {
                return result;
              }

              @Override
              public boolean isSuccess() {
                return false; // force not ready
              }
            };
          }
        };
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(resultCondition)
            .build();

    final var reconcileResult = workflow.reconcile(new TestCustomResource(), mockContext);
    assertEquals(
        result, reconcileResult.getNotReadyDependentResult(dr1, Integer.class).orElseThrow());
  }

  @Test
  void shouldThrowIllegalArgumentExceptionIfTypesDoNotMatch() {
    final var result = "FOO";
    final var resultCondition =
        new DetailedCondition<>() {
          @Override
          public Result<Object> detailedIsMet(
              DependentResource<Object, HasMetadata> dependentResource,
              HasMetadata primary,
              Context<HasMetadata> context) {
            return new Result<>() {
              @Override
              public Object getDetail() {
                return result;
              }

              @Override
              public boolean isSuccess() {
                return false; // force not ready
              }
            };
          }
        };
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(resultCondition)
            .build();

    final var reconcileResult = workflow.reconcile(new TestCustomResource(), mockContext);
    final var expectedResultType = Integer.class;
    final var e =
        assertThrows(
            IllegalArgumentException.class,
            () -> reconcileResult.getNotReadyDependentResult(dr1, expectedResultType));
    final var message = e.getMessage();
    assertTrue(message.contains(dr1.name()));
    assertTrue(message.contains(expectedResultType.getSimpleName()));
    assertTrue(message.contains(result));
  }

  @Test
  void shouldReturnEmptyIfNoConditionResultExists() {
    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .withReadyPostcondition(notMetCondition)
            .build();

    final var reconcileResult = workflow.reconcile(new TestCustomResource(), mockContext);
    assertTrue(reconcileResult.getNotReadyDependentResult(dr1, Integer.class).isEmpty());
  }

  private Condition<?, TestCustomResource> rendezvousCondition(CyclicBarrier barrier) {
    return (dependentResource, primary, context) -> {
      try {
        barrier.await(5, TimeUnit.SECONDS);
        return true;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException(e);
      } catch (BrokenBarrierException | TimeoutException e) {
        throw new IllegalStateException("activation conditions were serialized", e);
      }
    };
  }

  private Condition<?, TestCustomResource> throwingCondition() {
    return (dependentResource, primary, context) -> {
      throw new IllegalStateException("Test exception");
    };
  }
}
