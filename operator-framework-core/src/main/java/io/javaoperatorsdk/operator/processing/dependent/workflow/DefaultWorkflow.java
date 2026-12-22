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

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Deleter;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.api.reconciler.dependent.GarbageCollected;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.KubernetesDependentResource;

import static io.javaoperatorsdk.operator.api.reconciler.dependent.managed.DefaultManagedWorkflowAndDependentResourceContext.CLEANUP_RESULT_KEY;
import static io.javaoperatorsdk.operator.api.reconciler.dependent.managed.DefaultManagedWorkflowAndDependentResourceContext.RECONCILE_RESULT_KEY;

/**
 * Dependents definition: so if B depends on A, the B is dependent of A.
 *
 * @param <P> primary resource
 */
@SuppressWarnings("rawtypes")
class DefaultWorkflow<P extends HasMetadata> implements Workflow<P> {

  private static final Logger log = LoggerFactory.getLogger(DefaultWorkflow.class);

  private final Map<String, DependentResourceNode> dependentResourceNodes;
  private final Set<DependentResourceNode> topLevelResources;
  private final Set<DependentResourceNode> bottomLevelResource;

  private final boolean throwExceptionAutomatically;
  private final boolean hasCleaner;

  DefaultWorkflow(Set<DependentResourceNode> dependentResourceNodes) {
    this(dependentResourceNodes, THROW_EXCEPTION_AUTOMATICALLY_DEFAULT, false);
  }

  DefaultWorkflow(
      Set<DependentResourceNode> dependentResourceNodes,
      boolean throwExceptionAutomatically,
      boolean hasCleaner) {
    this.throwExceptionAutomatically = throwExceptionAutomatically;
    this.hasCleaner = hasCleaner;

    if (dependentResourceNodes == null) {
      this.topLevelResources = Collections.emptySet();
      this.bottomLevelResource = Collections.emptySet();
      this.dependentResourceNodes = Collections.emptyMap();
    } else {
      this.topLevelResources = new HashSet<>(dependentResourceNodes.size());
      this.bottomLevelResource = new HashSet<>(dependentResourceNodes);
      this.dependentResourceNodes = toMap(dependentResourceNodes);
      warnIfNotMetPolicyIgnored(dependentResourceNodes);
    }
  }

  protected DefaultWorkflow(
      Map<String, DependentResourceNode> dependentResourceNodes,
      Set<DependentResourceNode> bottomLevelResource,
      Set<DependentResourceNode> topLevelResources,
      boolean throwExceptionAutomatically,
      boolean hasCleaner) {
    this.throwExceptionAutomatically = throwExceptionAutomatically;
    this.hasCleaner = hasCleaner;
    this.topLevelResources = topLevelResources;
    this.bottomLevelResource = bottomLevelResource;
    this.dependentResourceNodes = dependentResourceNodes;
    if (dependentResourceNodes != null) {
      warnIfNotMetPolicyIgnored(dependentResourceNodes.values());
    }
  }

  private static void warnIfNotMetPolicyIgnored(Collection<DependentResourceNode> nodes) {
    for (var node : nodes) {
      if (node.getReconcilePreconditionNotMetPolicy() != NotMetPolicy.DELETE
          && node.getReconcilePrecondition().isEmpty()) {
        log.warn(
            "Reconcile precondition not met policy {} is ignored for dependent resource '{}'"
                + " because it has no reconcile precondition",
            node.getReconcilePreconditionNotMetPolicy(),
            node.getDependentResource().name());
      }
    }
  }

  @SuppressWarnings("unchecked")
  private Map<String, DependentResourceNode> toMap(Set<DependentResourceNode> nodes) {
    if (nodes == null || nodes.isEmpty()) {
      return Collections.emptyMap();
    }

    final var map = new HashMap<String, DependentResourceNode>(nodes.size());
    for (DependentResourceNode node : nodes) {
      if (node.getDependsOn().isEmpty()) {
        topLevelResources.add(node);
      } else {
        for (DependentResourceNode dependsOn : (List<DependentResourceNode>) node.getDependsOn()) {
          bottomLevelResource.remove(dependsOn);
        }
      }
      map.put(node.getDependentResource().name(), node);
    }
    if (topLevelResources.isEmpty()) {
      throw new IllegalStateException(
          "No top-level dependent resources found. This might indicate a cyclic Set of"
              + " DependentResourceNode has been provided.");
    }
    checkForCycles(nodes);
    return map;
  }

  @SuppressWarnings("unchecked")
  private void checkForCycles(Set<DependentResourceNode> nodes) {
    var remainingDependsOn = new HashMap<DependentResourceNode, Integer>(nodes.size());
    nodes.forEach(node -> remainingDependsOn.put(node, node.getDependsOn().size()));
    var toProcess = new ArrayDeque<DependentResourceNode>(topLevelResources);
    var processed = new HashSet<DependentResourceNode>(nodes.size());
    while (!toProcess.isEmpty()) {
      var node = toProcess.poll();
      processed.add(node);
      for (var dependent : (List<DependentResourceNode>) node.getParents()) {
        if (remainingDependsOn.merge(dependent, -1, Integer::sum) == 0) {
          toProcess.add(dependent);
        }
      }
    }
    if (processed.size() != nodes.size()) {
      var notProcessed =
          nodes.stream()
              .filter(node -> !processed.contains(node))
              .map(node -> node.getDependentResource().name())
              .sorted()
              .toList();
      throw new IllegalStateException(
          "Cycle(s) between dependent resources. Dependent resources in or depending on a cycle: "
              + notProcessed);
    }
  }

  @Override
  public WorkflowReconcileResult reconcile(P primary, Context<P> context) {
    WorkflowReconcileExecutor<P> workflowReconcileExecutor =
        new WorkflowReconcileExecutor<>(this, primary, context);
    var result = workflowReconcileExecutor.reconcile();
    context.managedWorkflowAndDependentResourceContext().put(RECONCILE_RESULT_KEY, result);
    if (throwExceptionAutomatically) {
      result.throwAggregateExceptionIfErrorsPresent();
    }
    return result;
  }

  @Override
  public WorkflowCleanupResult cleanup(P primary, Context<P> context) {
    WorkflowCleanupExecutor<P> workflowCleanupExecutor =
        new WorkflowCleanupExecutor<>(this, primary, context);
    var result = workflowCleanupExecutor.cleanup();
    context.managedWorkflowAndDependentResourceContext().put(CLEANUP_RESULT_KEY, result);
    if (throwExceptionAutomatically) {
      result.throwAggregateExceptionIfErrorsPresent();
    }
    return result;
  }

  public Set<DependentResourceNode> getTopLevelDependentResources() {
    return topLevelResources;
  }

  public Set<DependentResourceNode> getBottomLevelDependentResources() {
    return bottomLevelResource;
  }

  @Override
  public boolean hasCleaner() {
    return hasCleaner;
  }

  static boolean isDeletable(Class<? extends DependentResource> drClass) {
    final var isDeleter = Deleter.class.isAssignableFrom(drClass);
    if (!isDeleter) {
      return false;
    }

    if (KubernetesDependentResource.class.isAssignableFrom(drClass)) {
      return !GarbageCollected.class.isAssignableFrom(drClass);
    }
    return true;
  }

  @Override
  public boolean isEmpty() {
    return dependentResourceNodes.isEmpty();
  }

  @Override
  public int size() {
    return dependentResourceNodes.size();
  }

  @Override
  public Map<String, DependentResource> getDependentResourcesByName() {
    final var resources = new HashMap<String, DependentResource>(dependentResourceNodes.size());
    dependentResourceNodes.forEach(
        (name, node) -> resources.put(name, node.getDependentResource()));
    return resources;
  }

  public List<DependentResource> getDependentResourcesWithoutActivationCondition() {
    return dependentResourceNodes.values().stream()
        .filter(n -> n.getActivationCondition().isEmpty())
        .map(DependentResourceNode::getDependentResource)
        .toList();
  }
}
