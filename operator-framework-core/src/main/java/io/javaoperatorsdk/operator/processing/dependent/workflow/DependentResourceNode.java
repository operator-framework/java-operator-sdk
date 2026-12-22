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

import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;

@SuppressWarnings("rawtypes")
public class DependentResourceNode<R, P extends HasMetadata> {

  private final List<DependentResourceNode> dependsOn = new LinkedList<>();
  private final List<DependentResourceNode> parents = new LinkedList<>();
  private final List<DependentResourceNode> after = new LinkedList<>();
  private final List<DependentResourceNode> afterDependents = new LinkedList<>();

  private ConditionWithType<R, P, ?> reconcilePrecondition;
  private ConditionWithType<R, P, ?> deletePostcondition;
  private ConditionWithType<R, P, ?> readyPostcondition;
  private ConditionWithType<R, P, ?> activationCondition;
  private NotMetPolicy reconcilePreconditionNotMetPolicy;
  private final DependentResource<R, P> dependentResource;

  DependentResourceNode(DependentResource<R, P> dependentResource) {
    this(null, NotMetPolicy.DELETE, null, null, null, dependentResource);
  }

  /**
   * @deprecated use {@link #DependentResourceNode(Condition, NotMetPolicy, Condition, Condition,
   *     Condition, DependentResource)} instead, this constructor always uses {@link
   *     NotMetPolicy#DELETE} as the reconcile precondition not met policy
   */
  @Deprecated
  public DependentResourceNode(
      Condition<R, P> reconcilePrecondition,
      Condition<R, P> deletePostcondition,
      Condition<R, P> readyPostcondition,
      Condition<R, P> activationCondition,
      DependentResource<R, P> dependentResource) {
    this(
        reconcilePrecondition,
        NotMetPolicy.DELETE,
        deletePostcondition,
        readyPostcondition,
        activationCondition,
        dependentResource);
  }

  public DependentResourceNode(
      Condition<R, P> reconcilePrecondition,
      NotMetPolicy reconcilePreconditionNotMetPolicy,
      Condition<R, P> deletePostcondition,
      Condition<R, P> readyPostcondition,
      Condition<R, P> activationCondition,
      DependentResource<R, P> dependentResource) {
    setReconcilePrecondition(reconcilePrecondition);
    setReconcilePreconditionNotMetPolicy(reconcilePreconditionNotMetPolicy);
    setDeletePostcondition(deletePostcondition);
    setReadyPostcondition(readyPostcondition);
    setActivationCondition(activationCondition);
    this.dependentResource = dependentResource;
  }

  public List<DependentResourceNode> getDependsOn() {
    return dependsOn;
  }

  void addParent(DependentResourceNode parent) {
    parents.add(parent);
  }

  void addDependsOnRelation(DependentResourceNode node) {
    checkNotRelatedBoth(node, after);
    node.addParent(this);
    dependsOn.add(node);
  }

  /**
   * The nodes that need to be processed, i.e. reconciled, retained, deleted with their delete
   * postcondition met, or not activated, before this one is considered for reconciliation, without
   * requiring them to be reconciled or ready.
   *
   * @return the nodes this one is reconciled after
   */
  public List<DependentResourceNode> getAfter() {
    return after;
  }

  /**
   * The nodes that are reconciled after this one, see {@link #getAfter()}.
   *
   * @return the nodes reconciled after this one
   */
  public List<DependentResourceNode> getAfterDependents() {
    return afterDependents;
  }

  void addAfterRelation(DependentResourceNode node) {
    checkNotRelatedBoth(node, dependsOn);
    node.afterDependents.add(this);
    after.add(node);
  }

  private void checkNotRelatedBoth(
      DependentResourceNode node, List<DependentResourceNode> otherRelation) {
    if (otherRelation.contains(node)) {
      throw new IllegalStateException(
          "Dependent '"
              + dependentResource.name()
              + "' cannot both depend on and be reconciled after '"
              + node.getDependentResource().name()
              + "'");
    }
  }

  public List<DependentResourceNode> getParents() {
    return parents;
  }

  public Optional<ConditionWithType<R, P, ?>> getReconcilePrecondition() {
    return Optional.ofNullable(reconcilePrecondition);
  }

  public NotMetPolicy getReconcilePreconditionNotMetPolicy() {
    return reconcilePreconditionNotMetPolicy;
  }

  public Optional<ConditionWithType<R, P, ?>> getDeletePostcondition() {
    return Optional.ofNullable(deletePostcondition);
  }

  public Optional<ConditionWithType<R, P, ?>> getActivationCondition() {
    return Optional.ofNullable(activationCondition);
  }

  public Optional<ConditionWithType<R, P, ?>> getReadyPostcondition() {
    return Optional.ofNullable(readyPostcondition);
  }

  void setReconcilePrecondition(Condition<R, P> reconcilePrecondition) {
    this.reconcilePrecondition =
        reconcilePrecondition == null
            ? null
            : new ConditionWithType<>(reconcilePrecondition, Condition.Type.RECONCILE);
  }

  void setReconcilePreconditionNotMetPolicy(NotMetPolicy reconcilePreconditionNotMetPolicy) {
    this.reconcilePreconditionNotMetPolicy =
        reconcilePreconditionNotMetPolicy == null
            ? NotMetPolicy.DELETE
            : reconcilePreconditionNotMetPolicy;
  }

  void setDeletePostcondition(Condition<R, P> deletePostcondition) {
    this.deletePostcondition =
        deletePostcondition == null
            ? null
            : new ConditionWithType<>(deletePostcondition, Condition.Type.DELETE);
  }

  void setActivationCondition(Condition<R, P> activationCondition) {
    this.activationCondition =
        activationCondition == null
            ? null
            : new ConditionWithType<>(activationCondition, Condition.Type.ACTIVATION);
  }

  void setReadyPostcondition(Condition<R, P> readyPostcondition) {
    this.readyPostcondition =
        readyPostcondition == null
            ? null
            : new ConditionWithType<>(readyPostcondition, Condition.Type.READY);
  }

  public DependentResource<R, P> getDependentResource() {
    return dependentResource;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    DependentResourceNode<?, ?> that = (DependentResourceNode<?, ?>) o;
    return this.getDependentResource().name().equals(that.getDependentResource().name());
  }

  @Override
  public int hashCode() {
    return this.getDependentResource().name().hashCode();
  }

  @Override
  public String toString() {
    return "DependentResourceNode{" + getDependentResource() + '}';
  }
}
