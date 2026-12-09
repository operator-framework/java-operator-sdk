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
package io.javaoperatorsdk.operator.api.config.dependent;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.processing.dependent.workflow.Condition;
import io.javaoperatorsdk.operator.processing.dependent.workflow.NotMetPolicy;

public class DependentResourceSpec<R, P extends HasMetadata, C> {

  private final Class<? extends DependentResource<R, P>> dependentResourceClass;
  private final String name;
  private final Set<String> dependsOn;
  private final Set<String> after;
  private final Condition<?, ?> readyCondition;
  private final Condition<?, ?> reconcileCondition;
  private final NotMetPolicy reconcileConditionNotMetPolicy;
  private final Condition<?, ?> deletePostCondition;
  private final Condition<?, ?> activationCondition;
  private final String useEventSourceWithName;
  private C nullableConfiguration;

  public DependentResourceSpec(
      Class<? extends DependentResource<R, P>> dependentResourceClass,
      String name,
      Set<String> dependsOn,
      Condition<?, ?> readyCondition,
      Condition<?, ?> reconcileCondition,
      Condition<?, ?> deletePostCondition,
      Condition<?, ?> activationCondition,
      String useEventSourceWithName) {
    this(
        dependentResourceClass,
        name,
        dependsOn,
        readyCondition,
        reconcileCondition,
        NotMetPolicy.DELETE,
        deletePostCondition,
        activationCondition,
        useEventSourceWithName);
  }

  public DependentResourceSpec(
      Class<? extends DependentResource<R, P>> dependentResourceClass,
      String name,
      Set<String> dependsOn,
      Condition<?, ?> readyCondition,
      Condition<?, ?> reconcileCondition,
      NotMetPolicy reconcileConditionNotMetPolicy,
      Condition<?, ?> deletePostCondition,
      Condition<?, ?> activationCondition,
      String useEventSourceWithName) {
    this(
        dependentResourceClass,
        name,
        dependsOn,
        Set.of(),
        readyCondition,
        reconcileCondition,
        reconcileConditionNotMetPolicy,
        deletePostCondition,
        activationCondition,
        useEventSourceWithName);
  }

  public DependentResourceSpec(
      Class<? extends DependentResource<R, P>> dependentResourceClass,
      String name,
      Set<String> dependsOn,
      Set<String> after,
      Condition<?, ?> readyCondition,
      Condition<?, ?> reconcileCondition,
      NotMetPolicy reconcileConditionNotMetPolicy,
      Condition<?, ?> deletePostCondition,
      Condition<?, ?> activationCondition,
      String useEventSourceWithName) {
    this.dependentResourceClass = dependentResourceClass;
    this.name = name;
    this.dependsOn = dependsOn;
    this.after = after == null ? Set.of() : after;
    this.readyCondition = readyCondition;
    this.reconcileCondition = reconcileCondition;
    this.reconcileConditionNotMetPolicy =
        reconcileConditionNotMetPolicy == null
            ? NotMetPolicy.DELETE
            : reconcileConditionNotMetPolicy;
    this.deletePostCondition = deletePostCondition;
    this.activationCondition = activationCondition;
    this.useEventSourceWithName = useEventSourceWithName;
  }

  public Class<? extends DependentResource<R, P>> getDependentResourceClass() {
    return dependentResourceClass;
  }

  public String getName() {
    return name;
  }

  @Override
  public String toString() {
    return "DependentResourceSpec{ name='"
        + name
        + "', type="
        + getDependentResourceClass().getCanonicalName()
        + '}';
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    DependentResourceSpec<?, ?, ?> that = (DependentResourceSpec<?, ?, ?>) o;
    return name.equals(that.name);
  }

  @Override
  public int hashCode() {
    return Objects.hash(name);
  }

  public Set<String> getDependsOn() {
    return dependsOn;
  }

  public Set<String> getAfter() {
    return after;
  }

  @SuppressWarnings("rawtypes")
  public Condition getReadyCondition() {
    return readyCondition;
  }

  @SuppressWarnings("rawtypes")
  public Condition getReconcileCondition() {
    return reconcileCondition;
  }

  public NotMetPolicy getReconcileConditionNotMetPolicy() {
    return reconcileConditionNotMetPolicy;
  }

  @SuppressWarnings("rawtypes")
  public Condition getDeletePostCondition() {
    return deletePostCondition;
  }

  @SuppressWarnings("rawtypes")
  public Condition getActivationCondition() {
    return activationCondition;
  }

  public Optional<String> getUseEventSourceWithName() {
    return Optional.ofNullable(useEventSourceWithName);
  }

  public Optional<C> getConfiguration() {
    return Optional.ofNullable(nullableConfiguration);
  }

  protected void setNullableConfiguration(C configuration) {
    this.nullableConfiguration = configuration;
  }
}
