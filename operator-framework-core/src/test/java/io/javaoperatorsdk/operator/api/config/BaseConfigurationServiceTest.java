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
package io.javaoperatorsdk.operator.api.config;

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.Secret;
import io.javaoperatorsdk.operator.api.config.dependent.DependentResourceSpec;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.Workflow;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Dependent;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.KubernetesDependentResource;
import io.javaoperatorsdk.operator.processing.dependent.workflow.Condition;
import io.javaoperatorsdk.operator.processing.dependent.workflow.NotMetPolicy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class BaseConfigurationServiceTest {

  private final BaseConfigurationService configurationService = new BaseConfigurationService();

  @Test
  void readsTriggerReconcilerOnAllEvents() {
    assertThat(
            configurationService
                .configFor(new AllEventsReconciler())
                .triggerReconcilerOnAllEvents())
        .isTrue();
  }

  @Test
  void readsDeprecatedTriggerReconcilerOnAllEventAttribute() {
    assertThat(
            configurationService
                .configFor(new DeprecatedAllEventsReconciler())
                .triggerReconcilerOnAllEvents())
        .isTrue();
  }

  @Test
  void triggerReconcilerOnAllEventsDefaultsToFalse() {
    assertThat(
            configurationService.configFor(new DefaultReconciler()).triggerReconcilerOnAllEvents())
        .isFalse();
  }

  @Test
  void readsReconcilePreconditionNotMetPolicy() {
    var specs =
        configurationService
            .configFor(new NotMetPolicyReconciler())
            .getWorkflowSpec()
            .orElseThrow()
            .getDependentResourceSpecs();

    assertThat(specs)
        .extracting(
            DependentResourceSpec::getName,
            DependentResourceSpec::getReconcileConditionNotMetPolicy)
        .containsExactlyInAnyOrder(
            tuple(RETAINED_DEPENDENT, NotMetPolicy.RETAIN),
            tuple(DEFAULT_DEPENDENT, NotMetPolicy.DELETE));
  }

  @Test
  void readsAfter() {
    var specs =
        configurationService
            .configFor(new NotMetPolicyReconciler())
            .getWorkflowSpec()
            .orElseThrow()
            .getDependentResourceSpecs();

    assertThat(specs)
        .extracting(DependentResourceSpec::getName, DependentResourceSpec::getAfter)
        .containsExactlyInAnyOrder(
            tuple(RETAINED_DEPENDENT, Set.of()),
            tuple(DEFAULT_DEPENDENT, Set.of(RETAINED_DEPENDENT)));
  }

  private static final String RETAINED_DEPENDENT = "retained";
  private static final String DEFAULT_DEPENDENT = "default";

  public static class ConfigMapDependent
      extends KubernetesDependentResource<ConfigMap, ConfigMap> {}

  public static class SecretDependent extends KubernetesDependentResource<Secret, ConfigMap> {}

  public static class NotMetCondition implements Condition<ConfigMap, ConfigMap> {
    @Override
    public boolean isMet(
        DependentResource<ConfigMap, ConfigMap> dependentResource,
        ConfigMap primary,
        Context<ConfigMap> context) {
      return false;
    }
  }

  @Workflow(
      dependents = {
        @Dependent(
            type = ConfigMapDependent.class,
            name = RETAINED_DEPENDENT,
            reconcilePrecondition = NotMetCondition.class,
            reconcilePreconditionNotMetPolicy = NotMetPolicy.RETAIN),
        @Dependent(
            type = SecretDependent.class,
            name = DEFAULT_DEPENDENT,
            reconcilePrecondition = NotMetCondition.class,
            after = RETAINED_DEPENDENT)
      })
  @ControllerConfiguration
  private static class NotMetPolicyReconciler implements Reconciler<ConfigMap> {
    @Override
    public UpdateControl<ConfigMap> reconcile(ConfigMap resource, Context<ConfigMap> context) {
      return UpdateControl.noUpdate();
    }
  }

  @ControllerConfiguration(triggerReconcilerOnAllEvents = true)
  private static class AllEventsReconciler implements Reconciler<ConfigMap> {
    @Override
    public UpdateControl<ConfigMap> reconcile(ConfigMap resource, Context<ConfigMap> context) {
      return UpdateControl.noUpdate();
    }
  }

  @SuppressWarnings("removal")
  @ControllerConfiguration(triggerReconcilerOnAllEvent = true)
  private static class DeprecatedAllEventsReconciler implements Reconciler<ConfigMap> {
    @Override
    public UpdateControl<ConfigMap> reconcile(ConfigMap resource, Context<ConfigMap> context) {
      return UpdateControl.noUpdate();
    }
  }

  @ControllerConfiguration
  private static class DefaultReconciler implements Reconciler<ConfigMap> {
    @Override
    public UpdateControl<ConfigMap> reconcile(ConfigMap resource, Context<ConfigMap> context) {
      return UpdateControl.noUpdate();
    }
  }
}
