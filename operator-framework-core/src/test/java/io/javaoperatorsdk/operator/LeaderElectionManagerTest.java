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
package io.javaoperatorsdk.operator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.fabric8.kubernetes.api.model.authorization.v1.ResourceRule;
import io.fabric8.kubernetes.api.model.authorization.v1.SelfSubjectRulesReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectRulesReviewStatus;
import io.fabric8.kubernetes.api.model.coordination.v1.Lease;
import io.fabric8.kubernetes.client.Config;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.LeaderElectionConfiguration;

import static io.fabric8.kubernetes.client.Config.KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY;
import static io.fabric8.kubernetes.client.Config.KUBERNETES_NAMESPACE_FILE;
import static io.javaoperatorsdk.operator.LeaderElectionManager.COORDINATION_GROUP;
import static io.javaoperatorsdk.operator.LeaderElectionManager.LEASES_RESOURCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LeaderElectionManagerTest {

  private LeaderElectionManager leaderElectionManager(Object selfSubjectReview) {
    return leaderElectionManager(selfSubjectReview, mock(ControllerManager.class));
  }

  private LeaderElectionManager leaderElectionManager(
      Object selfSubjectReview, ControllerManager controllerManager) {
    final var kubernetesClient = MockKubernetesClient.client(Lease.class, selfSubjectReview);
    when(kubernetesClient.getConfiguration()).thenReturn(Config.autoConfigure(null));
    var configurationService =
        ConfigurationService.newOverriddenConfigurationService(
            o ->
                o.withLeaderElectionConfiguration(new LeaderElectionConfiguration("test"))
                    .withKubernetesClient(kubernetesClient));
    return new LeaderElectionManager(controllerManager, configurationService);
  }

  @AfterEach
  void tearDown() {
    System.getProperties().remove(KUBERNETES_NAMESPACE_FILE);
    System.getProperties().remove(KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY);
  }

  @Test
  void testInitInferLeaseNamespace(@TempDir Path tempDir) throws IOException {
    var namespace = "foo";
    var namespacePath = tempDir.resolve("namespace");
    Files.writeString(namespacePath, namespace);

    System.setProperty(KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY, "false");
    System.setProperty(KUBERNETES_NAMESPACE_FILE, namespacePath.toString());

    final var leaderElectionManager = leaderElectionManager(null);
    leaderElectionManager.start();
    assertTrue(leaderElectionManager.isLeaderElectionEnabled());
  }

  @Test
  void testFailedToInitInferLeaseNamespace() {
    System.setProperty(KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY, "false");
    final var leaderElectionManager = leaderElectionManager(null);
    assertThrows(IllegalArgumentException.class, leaderElectionManager::start);
  }

  @Test
  void testInitPermissionsMultipleRulesWithResourceName(@TempDir Path tempDir) throws IOException {
    var namespace = "foo";
    var namespacePath = tempDir.resolve("namespace");
    Files.writeString(namespacePath, namespace);

    System.setProperty(KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY, "false");
    System.setProperty(KUBERNETES_NAMESPACE_FILE, namespacePath.toString());

    SelfSubjectRulesReview review = new SelfSubjectRulesReview();
    review.setStatus(new SubjectRulesReviewStatus());
    var resourceRule1 = new ResourceRule();
    resourceRule1.setApiGroups(Arrays.asList(COORDINATION_GROUP));
    resourceRule1.setResources(Arrays.asList(LEASES_RESOURCE));
    resourceRule1.setResourceNames(Arrays.asList("test"));
    resourceRule1.setVerbs(Arrays.asList("get", "update"));
    var resourceRule2 = new ResourceRule();
    resourceRule2.setApiGroups(Arrays.asList(COORDINATION_GROUP));
    resourceRule2.setResources(Arrays.asList(LEASES_RESOURCE));
    resourceRule2.setVerbs(Arrays.asList("create"));
    review.getStatus().setResourceRules(Arrays.asList(resourceRule1, resourceRule2));

    final var leaderElectionManager = leaderElectionManager(review);
    leaderElectionManager.start();
    assertTrue(leaderElectionManager.isLeaderElectionEnabled());
  }

  @Test
  void stopLeadingDoesNotInvokeSystemExitWhenStopWasCalledFirst() {
    // When stop() is called before the onStopLeading callback fires (which is what happens when
    // stop()'s future cancellation triggers the callback), stopLeading() must skip
    // System.exit(1). Otherwise calling stop() from inside a JVM shutdown hook deadlocks against
    // the java.lang.Shutdown class lock. If this regression is ever reintroduced, this test
    // method would terminate the JUnit JVM via System.exit(1) instead of failing cleanly.
    final var leaderElectionManager = leaderElectionManager(null);
    final var exitCount = new AtomicInteger();
    leaderElectionManager.setExitAction(status -> exitCount.incrementAndGet());
    leaderElectionManager.stop();
    leaderElectionManager.stopLeading();
    assertFalse(leaderElectionManager.isExitRequested());
    assertEquals(0, exitCount.get());
  }

  @Test
  void stopLeadingRequestsExitOnlyOnce() throws InterruptedException {
    final var leaderElectionManager = leaderElectionManager(null);
    final var exits = new CountDownLatch(2);
    leaderElectionManager.setExitAction(status -> exits.countDown());

    leaderElectionManager.stopLeading();
    leaderElectionManager.stopLeading();

    assertFalse(exits.await(500, TimeUnit.MILLISECONDS));
    assertEquals(1, exits.getCount());
  }

  @Test
  void startLeadingDoesNotStartEventProcessingAfterExitWasRequested() throws InterruptedException {
    final var controllerManager = mock(ControllerManager.class);
    final var leaderElectionManager = leaderElectionManager(null, controllerManager);
    final var exited = new CountDownLatch(1);
    leaderElectionManager.setExitAction(status -> exited.countDown());

    leaderElectionManager.stopLeading();
    assertTrue(exited.await(5, TimeUnit.SECONDS));
    leaderElectionManager.startLeading();

    verify(controllerManager, never()).startEventProcessing();
  }

  @Test
  void startLeadingStartsEventProcessingBeforeExitWasRequested() {
    final var controllerManager = mock(ControllerManager.class);
    final var leaderElectionManager = leaderElectionManager(null, controllerManager);

    leaderElectionManager.startLeading();

    verify(controllerManager).startEventProcessing();
  }

  @Test
  void testFailedToInitMissingPermission(@TempDir Path tempDir) throws IOException {
    var namespace = "foo";
    var namespacePath = tempDir.resolve("namespace");
    Files.writeString(namespacePath, namespace);

    System.setProperty(KUBERNETES_AUTH_TRYKUBECONFIG_SYSTEM_PROPERTY, "false");
    System.setProperty(KUBERNETES_NAMESPACE_FILE, namespacePath.toString());

    SelfSubjectRulesReview review = new SelfSubjectRulesReview();
    review.setStatus(new SubjectRulesReviewStatus());
    var resourceRule1 = new ResourceRule();
    resourceRule1.setApiGroups(Arrays.asList(COORDINATION_GROUP));
    resourceRule1.setResources(Arrays.asList(LEASES_RESOURCE));
    resourceRule1.setVerbs(Arrays.asList("get"));
    var resourceRule2 = new ResourceRule();
    resourceRule2.setApiGroups(Arrays.asList(COORDINATION_GROUP));
    resourceRule2.setResources(Arrays.asList(LEASES_RESOURCE));
    resourceRule2.setVerbs(Arrays.asList("update"));
    var resourceRule3 = new ResourceRule();
    resourceRule3.setApiGroups(Arrays.asList(COORDINATION_GROUP));
    resourceRule3.setResources(Arrays.asList(LEASES_RESOURCE));
    resourceRule3.setResourceNames(Arrays.asList("some-other-lease"));
    resourceRule3.setVerbs(Arrays.asList("create"));
    review.getStatus().setResourceRules(Arrays.asList(resourceRule1, resourceRule2, resourceRule3));

    final var leaderElectionManager = leaderElectionManager(review);
    assertThrows(OperatorException.class, leaderElectionManager::start);
  }
}
