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
package io.javaoperatorsdk.operator.baseapi.statuspatchnonlocking;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.javaoperatorsdk.annotation.Sample;
import io.javaoperatorsdk.operator.junit.LocallyRunOperatorExtension;

import static io.javaoperatorsdk.operator.baseapi.statuspatchnonlocking.StatusPatchLockingReconciler.MESSAGE;
import static io.javaoperatorsdk.operator.baseapi.statusupdatelocking.StatusUpdateLockingReconciler.WAIT_TIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Sample(
    tldr = "Status Patching Without Optimistic Locking for Non-SSA",
    description =
        """
        Tests status update behavior when not using Server-Side Apply (SSA), verifying that \
        optimistic locking is not enforced on status patches. The test also demonstrates proper \
        field deletion when values are set to null, ensuring correct status management without \
        SSA optimistic locking.
        """)
class StatusPatchNotLockingForNonSSAIT {

  public static final String TEST_RESOURCE_NAME = "test";

  @RegisterExtension
  LocallyRunOperatorExtension operator =
      LocallyRunOperatorExtension.builder()
          .withReconciler(StatusPatchLockingReconciler.class)
          .withConfigurationService(o -> o.withUseSSAToPatchPrimaryResource(false))
          .build();

  @Test
  void noOptimisticLockingDoneOnStatusUpdate() throws InterruptedException {
    var resource = operator.create(createResource());
    Thread.sleep(WAIT_TIME / 2);
    resource.getMetadata().setAnnotations(Map.of("key", "value"));
    operator.replace(resource);

    await()
        .pollDelay(Duration.ofMillis(WAIT_TIME))
        .untilAsserted(
            () -> {
              assertThat(
                      operator
                          .getReconcilerOfType(StatusPatchLockingReconciler.class)
                          .getNumberOfExecutions())
                  .isEqualTo(1);
              var actual = operator.get(StatusPatchLockingCustomResource.class, TEST_RESOURCE_NAME);
              assertThat(actual.getStatus()).isNotNull();
              assertThat(actual.getStatus().getValue()).isEqualTo(1);
              assertThat(actual.getMetadata().getGeneration()).isEqualTo(1);
            });
  }

  // see https://github.com/fabric8io/kubernetes-client/issues/4158
  @Test
  void valuesAreDeletedIfSetToNull() {
    var resource = operator.create(createResource());

    await()
        .untilAsserted(
            () -> {
              var actual = operator.get(StatusPatchLockingCustomResource.class, TEST_RESOURCE_NAME);
              assertThat(actual.getStatus()).isNotNull();
              assertThat(actual.getStatus().getMessage()).isEqualTo(MESSAGE);
            });

    // resource needs to be read again to we don't replace the with wrong managed fields
    resource = operator.get(StatusPatchLockingCustomResource.class, TEST_RESOURCE_NAME);
    resource.getSpec().setMessageInStatus(false);
    operator.replace(resource);

    await()
        .timeout(Duration.ofMinutes(3))
        .untilAsserted(
            () -> {
              var actual = operator.get(StatusPatchLockingCustomResource.class, TEST_RESOURCE_NAME);
              assertThat(actual.getStatus()).isNotNull();
              assertThat(actual.getStatus().getMessage()).isNull();
            });
  }

  StatusPatchLockingCustomResource createResource() {
    StatusPatchLockingCustomResource res = new StatusPatchLockingCustomResource();
    res.setSpec(new StatusPatchLockingCustomResourceSpec());
    res.setMetadata(new ObjectMetaBuilder().withName(TEST_RESOURCE_NAME).build());
    return res;
  }
}
