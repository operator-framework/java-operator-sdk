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

import java.time.Duration;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.javaoperatorsdk.annotation.Sample;
import io.javaoperatorsdk.operator.junit.LocallyRunOperatorExtension;

import static io.javaoperatorsdk.operator.workflow.retainprecondition.RetainPreconditionReconciler.CONFIG_MAP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Sample(
    tldr = "Retaining Resources When Reconcile Precondition Is Not Met",
    description =
        """
        Demonstrates the RETAIN policy of a reconcile precondition: while the precondition does \
        not hold, the dependent resource and the ones depending on it are neither reconciled nor \
        deleted. Once the precondition holds again, they are reconciled as usual.
        """)
class RetainPreconditionIT {

  static final String RESOURCE_NAME = "test1";
  static final String INITIAL_VALUE = "initial";
  static final String CHANGED_VALUE = "changed";

  RetainPreconditionReconciler reconciler = new RetainPreconditionReconciler();

  @RegisterExtension
  LocallyRunOperatorExtension extension =
      LocallyRunOperatorExtension.builder().withReconciler(reconciler).build();

  @Test
  void resourcesRetainedWhilePreconditionNotMet() {
    var resource = extension.create(testResource());
    assertResourcesHaveValue(INITIAL_VALUE);

    resource.getSpec().setPaused(true).setValue(CHANGED_VALUE);
    resource = extension.replace(resource);

    await()
        .untilAsserted(
            () -> assertThat(reconciler.getLastRetainedDependents()).containsExactly(CONFIG_MAP));
    assertResourcesHaveValue(INITIAL_VALUE);

    resource.getSpec().setPaused(false);
    extension.replace(resource);

    assertResourcesHaveValue(CHANGED_VALUE);
    await().untilAsserted(() -> assertThat(reconciler.getLastRetainedDependents()).isEmpty());
  }

  private void assertResourcesHaveValue(String value) {
    await()
        .timeout(Duration.ofSeconds(30))
        .untilAsserted(
            () -> {
              var configMap = extension.get(ConfigMap.class, RESOURCE_NAME);
              var secret = extension.get(Secret.class, RESOURCE_NAME);
              assertThat(configMap).isNotNull();
              assertThat(configMap.getData()).containsEntry(ConfigMapDependent.DATA_KEY, value);
              assertThat(secret).isNotNull();
              assertThat(secret.getData()).containsKey(SecretDependent.DATA_KEY);
              assertThat(decode(secret.getData().get(SecretDependent.DATA_KEY))).isEqualTo(value);
            });
  }

  private static String decode(String value) {
    return new String(Base64.getDecoder().decode(value));
  }

  private RetainPreconditionCustomResource testResource() {
    var resource = new RetainPreconditionCustomResource();
    resource.setMetadata(new ObjectMetaBuilder().withName(RESOURCE_NAME).build());
    resource.setSpec(new RetainPreconditionSpec().setValue(INITIAL_VALUE));
    return resource;
  }
}
