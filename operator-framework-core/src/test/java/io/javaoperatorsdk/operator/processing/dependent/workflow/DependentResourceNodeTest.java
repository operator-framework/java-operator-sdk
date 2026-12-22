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

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.javaoperatorsdk.operator.api.config.dependent.DependentResourceSpec;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResourceFactory;
import io.javaoperatorsdk.operator.processing.dependent.EmptyTestDependentResource;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static org.assertj.core.api.Assertions.assertThat;

class DependentResourceNodeTest {

  private final EmptyTestDependentResource dependentResource = new EmptyTestDependentResource();

  @Test
  void keepsExplicitReconcilePreconditionNotMetPolicy() {
    var node =
        new DependentResourceNode<>(null, NotMetPolicy.RETAIN, null, null, null, dependentResource);

    assertThat(node.getReconcilePreconditionNotMetPolicy()).isEqualTo(NotMetPolicy.RETAIN);
  }

  @Test
  void nullReconcilePreconditionNotMetPolicyDefaultsToDelete() {
    var node = new DependentResourceNode<>(null, null, null, null, null, dependentResource);

    assertThat(node.getReconcilePreconditionNotMetPolicy()).isEqualTo(NotMetPolicy.DELETE);
  }

  @Test
  void nodeWithoutConditionsUsesDelete() {
    var node = new DependentResourceNode<>(dependentResource);

    assertThat(node.getReconcilePreconditionNotMetPolicy()).isEqualTo(NotMetPolicy.DELETE);
  }

  @Test
  @SuppressWarnings("unchecked")
  void defaultFactoryPropagatesPolicyFromSpec() {
    var spec =
        new DependentResourceSpec<Deployment, TestCustomResource, Void>(
            EmptyTestDependentResource.class,
            "test",
            Set.of(),
            Set.of(),
            null,
            null,
            NotMetPolicy.RETAIN,
            null,
            null,
            null);

    var node = DependentResourceFactory.DEFAULT.createNodeFrom(spec, dependentResource);

    assertThat(node.getReconcilePreconditionNotMetPolicy()).isEqualTo(NotMetPolicy.RETAIN);
  }
}
