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
package io.javaoperatorsdk.operator.workflow.retainprecondition;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.Workflow;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Dependent;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.processing.dependent.workflow.NotMetPolicy;

@Workflow(
    dependents = {
      @Dependent(
          name = RetainPreconditionReconciler.CONFIG_MAP,
          type = ConfigMapDependent.class,
          reconcilePrecondition = NotPausedCondition.class,
          reconcilePreconditionNotMetPolicy = NotMetPolicy.RETAIN),
      @Dependent(type = SecretDependent.class, dependsOn = RetainPreconditionReconciler.CONFIG_MAP)
    })
@ControllerConfiguration
public class RetainPreconditionReconciler implements Reconciler<RetainPreconditionCustomResource> {

  public static final String CONFIG_MAP = "ConfigMap";

  private final AtomicReference<List<String>> lastRetainedDependents =
      new AtomicReference<>(List.of());

  @Override
  public UpdateControl<RetainPreconditionCustomResource> reconcile(
      RetainPreconditionCustomResource resource,
      Context<RetainPreconditionCustomResource> context) {
    context
        .managedWorkflowAndDependentResourceContext()
        .getWorkflowReconcileResult()
        .ifPresent(
            r ->
                lastRetainedDependents.set(
                    r.getRetainedDependents().stream().map(DependentResource::name).toList()));
    return UpdateControl.noUpdate();
  }

  public List<String> getLastRetainedDependents() {
    return lastRetainedDependents.get();
  }
}
