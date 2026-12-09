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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Deleter;
import io.javaoperatorsdk.operator.api.reconciler.dependent.ReconcileResult;

@SuppressWarnings({"rawtypes", "unchecked"})
class WorkflowReconcileExecutor<P extends HasMetadata> extends AbstractWorkflowExecutor<P> {

  private static final Logger log = LoggerFactory.getLogger(WorkflowReconcileExecutor.class);
  private static final String RECONCILE = "reconcile";
  private static final String DELETE = "delete";

  private final Set<DependentResourceNode<?, P>> conditionNotMetNodes =
      ConcurrentHashMap.newKeySet();

  public WorkflowReconcileExecutor(DefaultWorkflow<P> workflow, P primary, Context<P> context) {
    super(workflow, primary, context);
  }

  public synchronized WorkflowReconcileResult reconcile() {
    for (DependentResourceNode dependentResourceNode : workflow.getTopLevelDependentResources()) {
      handleReconcile(dependentResourceNode);
    }
    waitForScheduledExecutionsToRun();
    return createReconcileResult();
  }

  @Override
  protected Logger logger() {
    return log;
  }

  @Override
  protected void onNodeExecutionFinished(DependentResourceNode<?, P> dependentResourceNode) {
    if (conditionNotMetNodes.remove(dependentResourceNode)) {
      handleReconcileOrActivationConditionNotMet(dependentResourceNode);
    }
  }

  private synchronized <R> void handleReconcile(DependentResourceNode<R, P> dependentResourceNode) {
    log.debug("Considering for reconcile: {} primaryID: {}", dependentResourceNode, primaryID);

    final var alreadyVisited = alreadyVisited(dependentResourceNode);
    final var executingNow = isExecutingNow(dependentResourceNode);
    final var isWaitingOnParents = !allParentsReconciledAndReady(dependentResourceNode);
    final var isWaitingOnAfter = !allAfterProcessed(dependentResourceNode);
    final var isMarkedForDelete = isMarkedForDelete(dependentResourceNode);
    final var hasErroredParent = hasErroredParent(dependentResourceNode);
    if (isWaitingOnParents
        || isWaitingOnAfter
        || alreadyVisited
        || executingNow
        || isMarkedForDelete
        || hasErroredParent) {
      if (log.isDebugEnabled()) {
        final var causes = new ArrayList<String>();
        if (alreadyVisited) {
          causes.add("already visited");
        }
        if (executingNow) {
          causes.add("executing now");
        }
        if (isMarkedForDelete) {
          causes.add("marked for delete");
        }
        if (isWaitingOnParents) {
          causes.add("waiting on parents");
        }
        if (isWaitingOnAfter) {
          causes.add("waiting on dependents it is after");
        }
        if (hasErroredParent) {
          causes.add("errored parent");
        }
        log.debug(
            "Skipping: {} primaryID: {} causes: {}",
            dependentResourceNode,
            primaryID,
            String.join(", ", causes));
      }
      return;
    }

    submit(dependentResourceNode, new NodeReconcileExecutor<>(dependentResourceNode), RECONCILE);
  }

  private synchronized void handleDelete(DependentResourceNode dependentResourceNode) {
    log.debug("Submitting for delete: {}", dependentResourceNode);

    final var alreadyVisited = alreadyVisited(dependentResourceNode);
    final var executingNow = isExecutingNow(dependentResourceNode);
    final var isNotMarkedForDelete = !isMarkedForDelete(dependentResourceNode);
    final var isWaitingOnDependents = !allDependentsDeletedAlready(dependentResourceNode);
    if (isNotMarkedForDelete || alreadyVisited || executingNow || isWaitingOnDependents) {
      if (log.isDebugEnabled()) {
        final var causes = new ArrayList<String>();
        if (alreadyVisited) {
          causes.add("already visited");
        }
        if (executingNow) {
          causes.add("executing now");
        }
        if (isNotMarkedForDelete) {
          causes.add("not marked for delete");
        }
        if (isWaitingOnDependents) {
          causes.add("waiting on dependents");
        }
        log.debug(
            "Skipping submit for delete of: {} primaryID: {} causes: {}",
            dependentResourceNode,
            primaryID,
            String.join(", ", causes));
      }
      return;
    }

    submit(dependentResourceNode, new NodeDeleteExecutor<>(dependentResourceNode), DELETE);
  }

  private boolean allDependentsDeletedAlready(DependentResourceNode<?, P> dependentResourceNode) {
    var dependents = dependentResourceNode.getParents();
    var afterDependents = dependentResourceNode.getAfterDependents();
    return dependents.stream()
            .allMatch(
                d -> alreadyVisited(d) && isReady(d) && !isInError(d) && postDeleteConditionMet(d))
        && afterDependents.stream()
            .filter(this::isMarkedForDelete)
            .allMatch(d -> alreadyVisited(d) && !isInError(d) && postDeleteConditionMet(d));
  }

  private class NodeReconcileExecutor<R> extends NodeExecutor<R, P> {

    private NodeReconcileExecutor(DependentResourceNode<R, P> dependentResourceNode) {
      super(dependentResourceNode, WorkflowReconcileExecutor.this);
    }

    @Override
    protected void doRun(DependentResourceNode<R, P> dependentResourceNode) {
      final var activationConditionMet =
          isConditionMet(dependentResourceNode.getActivationCondition(), dependentResourceNode);
      registerOrDeregisterEventSourceBasedOnActivation(
          activationConditionMet, dependentResourceNode);
      if (!activationConditionMet) {
        conditionNotMetNodes.add(dependentResourceNode);
        return;
      }
      if (!isConditionMet(
          dependentResourceNode.getReconcilePrecondition(), dependentResourceNode)) {
        if (reconcilePreconditionNotMetPolicy(dependentResourceNode) == NotMetPolicy.RETAIN) {
          log.debug(
              "Retaining, reconcile precondition not met for: {} primaryID: {}",
              dependentResourceNode,
              primaryID);
          createOrGetResultFor(dependentResourceNode).markAsRetained().markAsVisited();
          handleAfterDependentsReconcile(dependentResourceNode);
        } else {
          conditionNotMetNodes.add(dependentResourceNode);
        }
        return;
      }

      final var dependentResource = dependentResourceNode.getDependentResource();
      log.debug("Reconciling for primary: {} node: {} ", primaryID, dependentResourceNode);
      ReconcileResult reconcileResult = dependentResource.reconcile(primary, context);
      final var detailBuilder = createOrGetResultFor(dependentResourceNode);

      boolean isReadyPostconditionMet =
          isConditionMet(dependentResourceNode.getReadyPostcondition(), dependentResourceNode);
      detailBuilder.withReconcileResult(reconcileResult).markAsVisited();
      handleAfterDependentsReconcile(dependentResourceNode);
      if (isReadyPostconditionMet) {
        log.debug(
            "Setting already reconciled for: {} primaryID: {}", dependentResourceNode, primaryID);
        handleDependentsReconcile(dependentResourceNode);
      } else {
        log.debug("Setting already reconciled but not ready for: {}", dependentResourceNode);
      }
    }
  }

  private class NodeDeleteExecutor<R> extends NodeExecutor<R, P> {

    private NodeDeleteExecutor(DependentResourceNode<R, P> dependentResourceNode) {
      super(dependentResourceNode, WorkflowReconcileExecutor.this);
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void doRun(DependentResourceNode<R, P> dependentResourceNode) {
      boolean deletePostConditionMet = true;
      var active =
          isConditionMet(dependentResourceNode.getActivationCondition(), dependentResourceNode);
      registerOrDeregisterEventSourceBasedOnActivation(active, dependentResourceNode);
      if (active) {
        // GarbageCollected status is irrelevant here, as this method is only called when a
        // precondition does not hold,
        // a deleter should be deleted even if it is otherwise garbage collected
        final var dependentResource = dependentResourceNode.getDependentResource();
        if (dependentResource instanceof Deleter) {
          ((Deleter<P>) dependentResource).delete(primary, context);
        }
        deletePostConditionMet =
            isConditionMet(dependentResourceNode.getDeletePostcondition(), dependentResourceNode);
      }
      createOrGetResultFor(dependentResourceNode).markAsVisited();
      if (deletePostConditionMet) {
        handleDependentDeleted(dependentResourceNode);
        handleAfterDependentsReconcile(dependentResourceNode);
      }
    }
  }

  private synchronized void handleDependentDeleted(
      DependentResourceNode<?, P> dependentResourceNode) {
    dependentResourceNode
        .getDependsOn()
        .forEach(
            dr -> {
              log.debug(
                  "Handle deleted for: {} with dependent: {} primaryID: {}",
                  dr,
                  dependentResourceNode,
                  primaryID);
              handleDelete(dr);
            });
    dependentResourceNode.getAfter().forEach(this::handleDelete);
  }

  private synchronized void handleAfterDependentsReconcile(
      DependentResourceNode<?, P> dependentResourceNode) {
    dependentResourceNode
        .getAfterDependents()
        .forEach(
            d -> {
              log.debug(
                  "Handle reconcile for: {} after: {} primaryID: {}",
                  d,
                  dependentResourceNode,
                  primaryID);
              handleReconcile(d);
            });
  }

  private synchronized void handleDependentsReconcile(
      DependentResourceNode<?, P> dependentResourceNode) {
    var dependents = dependentResourceNode.getParents();
    dependents.forEach(
        d -> {
          log.debug(
              "Handle reconcile for dependent: {} of parent:{} primaryID: {}",
              d,
              dependentResourceNode,
              primaryID);
          handleReconcile(d);
        });
  }

  private void handleReconcileOrActivationConditionNotMet(
      DependentResourceNode<?, P> dependentResourceNode) {
    Set<DependentResourceNode> bottomNodes = new HashSet<>();
    markDependentsForDelete(dependentResourceNode, bottomNodes);
    bottomNodes.forEach(this::handleDelete);
    handleDelete(dependentResourceNode);
  }

  private void markDependentsForDelete(
      DependentResourceNode<?, P> dependentResourceNode, Set<DependentResourceNode> bottomNodes) {
    var dependents = dependentResourceNode.getParents();
    createOrGetResultFor(dependentResourceNode).markForDelete();
    if (dependents.isEmpty()) {
      bottomNodes.add(dependentResourceNode);
    } else {
      dependents.forEach(d -> markDependentsForDelete(d, bottomNodes));
    }
  }

  private boolean allParentsReconciledAndReady(DependentResourceNode<?, ?> dependentResourceNode) {
    return dependentResourceNode.getDependsOn().isEmpty()
        || dependentResourceNode.getDependsOn().stream()
            .allMatch(d -> alreadyVisited(d) && isReady(d) && !isRetained(d));
  }

  private boolean allAfterProcessed(DependentResourceNode<?, P> dependentResourceNode) {
    return dependentResourceNode.getAfter().stream().allMatch(this::isProcessed);
  }

  private boolean isProcessed(DependentResourceNode<?, P> dependentResourceNode) {
    return alreadyVisited(dependentResourceNode)
        && !isInError(dependentResourceNode)
        && (!isMarkedForDelete(dependentResourceNode)
            || postDeleteConditionMet(dependentResourceNode));
  }

  private boolean isRetained(DependentResourceNode<?, P> dependentResourceNode) {
    return getResultFlagFor(dependentResourceNode, BaseWorkflowResult.DetailBuilder::isRetained);
  }

  private NotMetPolicy reconcilePreconditionNotMetPolicy(
      DependentResourceNode<?, P> dependentResourceNode) {
    return getResultFor(dependentResourceNode)
        .flatMap(r -> r.getConditionResult(Condition.Type.RECONCILE))
        .flatMap(r -> ((DetailedCondition.Result<?>) r).notMetPolicy())
        .orElse(dependentResourceNode.getReconcilePreconditionNotMetPolicy());
  }

  private boolean hasErroredParent(DependentResourceNode<?, ?> dependentResourceNode) {
    return dependentResourceNode.getDependsOn().stream().anyMatch(this::isInError)
        || dependentResourceNode.getAfter().stream().anyMatch(this::isInError);
  }

  private WorkflowReconcileResult createReconcileResult() {
    return new DefaultWorkflowReconcileResult(asDetails());
  }
}
