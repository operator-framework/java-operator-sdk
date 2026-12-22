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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.config.dependent.DependentResourceSpec;
import io.javaoperatorsdk.operator.api.config.workflow.WorkflowSpec;
import io.javaoperatorsdk.operator.api.reconciler.dependent.Deleter;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResourceFactory;
import io.javaoperatorsdk.operator.api.reconciler.dependent.GarbageCollected;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.KubernetesDependentResource;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@SuppressWarnings("rawtypes")
class WorkflowTest {

  private final List<String> warnings = new ArrayList<>();
  private Appender logAppender;
  private Logger logger;

  @BeforeEach
  void setupLogCapture() {
    logger = (Logger) LogManager.getLogger(DefaultWorkflow.class);
    logAppender =
        new AbstractAppender("test-appender", null, null, true, Property.EMPTY_ARRAY) {
          @Override
          public void append(LogEvent event) {
            if (event.getLevel() == Level.WARN) {
              warnings.add(event.getMessage().getFormattedMessage());
            }
          }
        };
    logAppender.start();
    logger.addAppender(logAppender);
  }

  @AfterEach
  void removeLogCapture() {
    logger.removeAppender(logAppender);
    logAppender.stop();
  }

  @Test
  void zeroTopLevelDRShouldThrowException() {
    var dr1 = mockDependent("dr1");
    var dr2 = mockDependent("dr2");
    var dr3 = mockDependent("dr3");

    var cyclicWorkflowBuilderSetup =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResourceAndConfigure(dr1)
            .dependsOn()
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .addDependentResourceAndConfigure(dr3)
            .dependsOn(dr2)
            .addDependentResourceAndConfigure(dr1)
            .dependsOn(dr2);

    assertThrows(IllegalStateException.class, cyclicWorkflowBuilderSetup::build);
  }

  @Test
  void calculatesTopLevelResources() {
    var dr1 = mockDependent("dr1");
    var dr2 = mockDependent("dr2");
    var independentDR = mockDependent("independentDR");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(independentDR)
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .buildAsDefaultWorkflow();

    Set<DependentResource> topResources =
        workflow.getTopLevelDependentResources().stream()
            .map(DependentResourceNode::getDependentResource)
            .collect(Collectors.toSet());

    assertThat(topResources).containsExactlyInAnyOrder(dr1, independentDR);
  }

  @Test
  void calculatesBottomLevelResources() {
    var dr1 = mockDependent("dr1");
    var dr2 = mockDependent("dr2");
    var independentDR = mockDependent("independentDR");

    final var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(independentDR)
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .dependsOn(dr1)
            .buildAsDefaultWorkflow();

    Set<DependentResource> bottomResources =
        workflow.getBottomLevelDependentResources().stream()
            .map(DependentResourceNode::getDependentResource)
            .collect(Collectors.toSet());

    assertThat(bottomResources).containsExactlyInAnyOrder(dr2, independentDR);
  }

  @Test
  void afterDependentIsNeitherTopNorBottomLevelTarget() {
    var dr1 = mockDependent("dr1");
    var dr2 = mockDependent("dr2");

    var workflow =
        new WorkflowBuilder<TestCustomResource>()
            .addDependentResource(dr1)
            .addDependentResourceAndConfigure(dr2)
            .after(dr1)
            .buildAsDefaultWorkflow();

    assertThat(dependentResourcesOf(workflow.getTopLevelDependentResources())).containsExactly(dr1);
    assertThat(dependentResourcesOf(workflow.getBottomLevelDependentResources()))
        .containsExactly(dr2);
  }

  @Test
  @SuppressWarnings("unchecked")
  void resolvesAfterRelationInManagedWorkflow() {
    var dr1 = mockDependent("dr1");
    var dr2 = mockDependent("dr2");
    var configurationService = mock(ConfigurationService.class);
    when(configurationService.dependentResourceFactory())
        .thenReturn(
            new DependentResourceFactory() {
              @Override
              public DependentResource createFrom(
                  DependentResourceSpec spec, ControllerConfiguration controllerConfiguration) {
                return "dr1".equals(spec.getName()) ? dr1 : dr2;
              }
            });
    var configuration = mock(ControllerConfiguration.class);
    when(configuration.getConfigurationService()).thenReturn(configurationService);
    when(configuration.getWorkflowSpec()).thenReturn(Optional.of(mock(WorkflowSpec.class)));
    var managedWorkflow =
        new ManagedWorkflowSupport()
            .createAsDefault(
                List.of(
                    ManagedWorkflowTestUtils.createDRSWithAfter("dr2", Set.of(), Set.of("dr1")),
                    ManagedWorkflowTestUtils.createDRS("dr1")));

    var workflow =
        (DefaultWorkflow<TestCustomResource>)
            managedWorkflow.resolve(mock(KubernetesClient.class), configuration);

    assertThat(dependentResourcesOf(workflow.getTopLevelDependentResources())).containsExactly(dr1);
    assertThat(dependentResourcesOf(workflow.getBottomLevelDependentResources()))
        .containsExactly(dr2);
    var bottom = workflow.getBottomLevelDependentResources().iterator().next();
    assertThat(dependentResourcesOf(Set.copyOf(bottom.getAfter()))).containsExactly(dr1);
  }

  private static Set<DependentResource> dependentResourcesOf(Set<DependentResourceNode> nodes) {
    return nodes.stream()
        .map(DependentResourceNode::getDependentResource)
        .collect(Collectors.toSet());
  }

  @Test
  void isDeletableShouldWork() {
    var dr = mock(DependentResource.class);
    assertFalse(DefaultWorkflow.isDeletable(dr.getClass()));

    dr = mock(DependentResource.class, withSettings().extraInterfaces(Deleter.class));
    assertTrue(DefaultWorkflow.isDeletable(dr.getClass()));

    dr = mock(KubernetesDependentResource.class);
    assertFalse(DefaultWorkflow.isDeletable(dr.getClass()));

    dr = mock(KubernetesDependentResource.class, withSettings().extraInterfaces(Deleter.class));
    assertTrue(DefaultWorkflow.isDeletable(dr.getClass()));

    dr =
        mock(
            KubernetesDependentResource.class,
            withSettings().extraInterfaces(Deleter.class, GarbageCollected.class));
    assertFalse(DefaultWorkflow.isDeletable(dr.getClass()));
  }

  @Test
  void warnsIfNotMetPolicyIsSetWithoutReconcilePrecondition() {
    new WorkflowBuilder<TestCustomResource>()
        .addDependentResourceAndConfigure(mockDependent("dr"))
        .withReconcilePrecondition(null, NotMetPolicy.RETAIN)
        .build();

    assertThat(warnings).singleElement().asString().contains("RETAIN", "'dr'");
  }

  @Test
  void doesNotWarnIfNotMetPolicyIsSetWithReconcilePrecondition() {
    new WorkflowBuilder<TestCustomResource>()
        .addDependentResource(mockDependent("dr1"))
        .addDependentResourceAndConfigure(mockDependent("dr2"))
        .withReconcilePrecondition(
            (dependentResource, primary, context) -> true, NotMetPolicy.RETAIN)
        .addDependentResourceAndConfigure(mockDependent("dr3"))
        .withReconcilePrecondition(null, NotMetPolicy.DELETE)
        .build();

    assertThat(warnings).isEmpty();
  }

  @Test
  @SuppressWarnings("unchecked")
  void warnsIfNotMetPolicyIsSetWithoutReconcilePreconditionInManagedWorkflow() {
    var spec =
        new DependentResourceSpec(
            DependentResource.class,
            "dr",
            Set.of(),
            Set.of(),
            null,
            null,
            NotMetPolicy.RETAIN,
            null,
            null,
            null);
    var dependentResource = mockDependent("dr");
    var configurationService = mock(ConfigurationService.class);
    when(configurationService.dependentResourceFactory())
        .thenReturn(
            new DependentResourceFactory() {
              @Override
              public DependentResource createFrom(
                  DependentResourceSpec spec, ControllerConfiguration controllerConfiguration) {
                return dependentResource;
              }
            });
    var configuration = mock(ControllerConfiguration.class);
    when(configuration.getConfigurationService()).thenReturn(configurationService);
    when(configuration.getWorkflowSpec()).thenReturn(Optional.of(mock(WorkflowSpec.class)));

    new DefaultManagedWorkflow<TestCustomResource>(List.of(spec), false)
        .resolve(mock(KubernetesClient.class), configuration);

    assertThat(warnings).singleElement().asString().contains("RETAIN", "'dr'");
  }

  static DependentResource mockDependent(String name) {
    var res = mock(DependentResource.class);
    when(res.name()).thenReturn(name);
    return res;
  }
}
