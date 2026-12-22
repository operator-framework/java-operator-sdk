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

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.javaoperatorsdk.operator.processing.dependent.EmptyTestDependentResource;
import io.javaoperatorsdk.operator.processing.dependent.workflow.NotMetPolicy;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static org.assertj.core.api.Assertions.assertThat;

class DependentResourceSpecTest {

  @Test
  void nullReconcileConditionNotMetPolicyDefaultsToDelete() {
    assertThat(specWith(null).getReconcileConditionNotMetPolicy()).isEqualTo(NotMetPolicy.DELETE);
  }

  @Test
  void keepsExplicitReconcileConditionNotMetPolicy() {
    assertThat(specWith(NotMetPolicy.RETAIN).getReconcileConditionNotMetPolicy())
        .isEqualTo(NotMetPolicy.RETAIN);
  }

  @Test
  void constructorWithoutPolicyUsesDelete() {
    var spec =
        new DependentResourceSpec<Deployment, TestCustomResource, Void>(
            EmptyTestDependentResource.class, "test", Set.of(), null, null, null, null, null);

    assertThat(spec.getReconcileConditionNotMetPolicy()).isEqualTo(NotMetPolicy.DELETE);
  }

  private static DependentResourceSpec<Deployment, TestCustomResource, Void> specWith(
      NotMetPolicy policy) {
    return new DependentResourceSpec<>(
        EmptyTestDependentResource.class,
        "test",
        Set.of(),
        Set.of(),
        null,
        null,
        policy,
        null,
        null,
        null);
  }
}
