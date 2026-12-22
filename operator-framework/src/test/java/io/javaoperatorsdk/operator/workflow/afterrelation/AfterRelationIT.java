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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.javaoperatorsdk.annotation.Sample;
import io.javaoperatorsdk.operator.junit.LocallyRunOperatorExtension;

import static io.javaoperatorsdk.operator.workflow.afterrelation.ConfigMapDependent.RECONCILED_BEFORE_TLS_SECRET;
import static io.javaoperatorsdk.operator.workflow.afterrelation.ConfigMapDependent.TLS_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Sample(
    tldr = "After Relation Between Dependent Resources",
    description =
        """
        Demonstrates the after relation: a ConfigMap is reconciled after an optional TLS Secret, \
        which is only created when TLS is enabled. Unlike with depends on, the ConfigMap is \
        reconciled even if the Secret's reconcile precondition does not hold, and it is not \
        deleted when the Secret is.
        """)
class AfterRelationIT {

  static final String RESOURCE_NAME = "test1";

  @RegisterExtension
  LocallyRunOperatorExtension extension =
      LocallyRunOperatorExtension.builder().withReconciler(new AfterRelationReconciler()).build();

  @Test
  void reconciledAfterOptionalDependent() {
    RECONCILED_BEFORE_TLS_SECRET.set(false);
    var resource = extension.create(testResource());
    assertState(false);

    resource.getSpec().setTlsEnabled(true);
    resource = extension.replace(resource);
    assertState(true);

    resource.getSpec().setTlsEnabled(false);
    extension.replace(resource);
    assertState(false);

    assertThat(RECONCILED_BEFORE_TLS_SECRET).isFalse();
  }

  private void assertState(boolean tlsEnabled) {
    await()
        .untilAsserted(
            () -> {
              var configMap = extension.get(ConfigMap.class, RESOURCE_NAME);
              var secret = extension.get(Secret.class, RESOURCE_NAME);
              assertThat(configMap).isNotNull();
              assertThat(configMap.getData()).containsEntry(TLS_KEY, String.valueOf(tlsEnabled));
              if (tlsEnabled) {
                assertThat(secret).isNotNull();
              } else {
                assertThat(secret).isNull();
              }
            });
  }

  private AfterRelationCustomResource testResource() {
    var resource = new AfterRelationCustomResource();
    resource.setMetadata(new ObjectMetaBuilder().withName(RESOURCE_NAME).build());
    resource.setSpec(new AfterRelationSpec());
    return resource;
  }
}
