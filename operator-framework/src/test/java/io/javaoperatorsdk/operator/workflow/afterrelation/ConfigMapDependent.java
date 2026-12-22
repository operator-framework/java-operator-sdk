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

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDKubernetesDependentResource;

public class ConfigMapDependent
    extends CRUDKubernetesDependentResource<ConfigMap, AfterRelationCustomResource> {

  public static final String TLS_KEY = "tls";
  public static final AtomicBoolean RECONCILED_BEFORE_TLS_SECRET = new AtomicBoolean();

  @Override
  protected ConfigMap desired(
      AfterRelationCustomResource primary, Context<AfterRelationCustomResource> context) {
    if (primary.getSpec().isTlsEnabled() && context.getSecondaryResource(Secret.class).isEmpty()) {
      RECONCILED_BEFORE_TLS_SECRET.set(true);
    }
    return new ConfigMapBuilder()
        .withNewMetadata()
        .withName(primary.getMetadata().getName())
        .withNamespace(primary.getMetadata().getNamespace())
        .endMetadata()
        .withData(Map.of(TLS_KEY, String.valueOf(primary.getSpec().isTlsEnabled())))
        .build();
  }
}
