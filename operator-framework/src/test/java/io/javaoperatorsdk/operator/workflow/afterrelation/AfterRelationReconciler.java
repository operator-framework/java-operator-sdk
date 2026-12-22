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
package io.javaoperatorsdk.operator.workflow.afterrelation;

import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.Workflow;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Dependent;

@Workflow(
    dependents = {
      @Dependent(
          name = AfterRelationReconciler.TLS_SECRET,
          type = TlsSecretDependent.class,
          reconcilePrecondition = TlsEnabledCondition.class),
      @Dependent(type = ConfigMapDependent.class, after = AfterRelationReconciler.TLS_SECRET)
    })
@ControllerConfiguration
public class AfterRelationReconciler implements Reconciler<AfterRelationCustomResource> {

  public static final String TLS_SECRET = "TlsSecret";

  @Override
  public UpdateControl<AfterRelationCustomResource> reconcile(
      AfterRelationCustomResource resource, Context<AfterRelationCustomResource> context) {
    return UpdateControl.noUpdate();
  }
}
