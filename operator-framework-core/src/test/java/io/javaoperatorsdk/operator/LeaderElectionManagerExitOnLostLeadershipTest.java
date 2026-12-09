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

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.authorization.v1.ResourceRuleBuilder;
import io.fabric8.kubernetes.api.model.authorization.v1.SelfSubjectRulesReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectRulesReviewStatusBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.server.mock.KubernetesMockServer;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.LeaderElectionConfigurationBuilder;

import static io.javaoperatorsdk.operator.LeaderElectionManager.COORDINATION_GROUP;
import static io.javaoperatorsdk.operator.LeaderElectionManager.LEASES_RESOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

@EnableKubernetesMockClient(crud = true)
class LeaderElectionManagerExitOnLostLeadershipTest {

  private static final String NAMESPACE = "default";
  private static final String LEASE_NAME = "test-lease";
  private static final String IDENTITY = "this-replica";

  KubernetesClient client;
  KubernetesMockServer server;

  private LeaderElectionManager manager;

  @AfterEach
  void tearDown() {
    if (manager != null) {
      manager.stop();
    }
  }

  @Test
  void shutdownHookStoppingTheManagerCompletesWhenLeadershipIsLost() throws Exception {
    allowLeaseAccess();
    manager = startedManager();
    var exitStatus = new AtomicInteger(-1);
    var hookCompleted = new CountDownLatch(1);
    manager.setExitAction(
        status -> {
          exitStatus.set(status);
          var hook = new Thread(manager::stop);
          hook.start();
          try {
            hook.join(10_000);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          if (!hook.isAlive()) {
            hookCompleted.countDown();
          }
        });

    awaitLeaderIs(IDENTITY);
    takeOverLease("another-replica");

    assertThat(hookCompleted.await(10, TimeUnit.SECONDS))
        .as("shutdown hook calling stop() completes after the exit was requested")
        .isTrue();
    assertThat(exitStatus.get()).isEqualTo(1);
  }

  private LeaderElectionManager startedManager() {
    var configuration =
        LeaderElectionConfigurationBuilder.aLeaderElectionConfiguration(LEASE_NAME)
            .withLeaseNamespace(NAMESPACE)
            .withIdentity(IDENTITY)
            .withLeaseDuration(Duration.ofSeconds(3))
            .withRenewDeadline(Duration.ofSeconds(2))
            .withRetryPeriod(Duration.ofMillis(250))
            .build();
    var configurationService =
        ConfigurationService.newOverriddenConfigurationService(
            o -> o.withLeaderElectionConfiguration(configuration).withKubernetesClient(client));
    var result = new LeaderElectionManager(mock(ControllerManager.class), configurationService);
    result.start();
    return result;
  }

  private void allowLeaseAccess() {
    var review = new SelfSubjectRulesReview();
    review.setStatus(
        new SubjectRulesReviewStatusBuilder()
            .withResourceRules(
                new ResourceRuleBuilder()
                    .withApiGroups(COORDINATION_GROUP)
                    .withResources(LEASES_RESOURCE)
                    .withVerbs("get", "create", "update")
                    .build())
            .build());
    server
        .expect()
        .post()
        .withPath("/apis/authorization.k8s.io/v1/selfsubjectrulesreviews")
        .andReturn(201, review)
        .always();
  }

  private void awaitLeaderIs(String identity) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(holder()).isEqualTo(identity));
  }

  private String holder() {
    var lease = client.leases().inNamespace(NAMESPACE).withName(LEASE_NAME).get();
    return lease == null ? null : lease.getSpec().getHolderIdentity();
  }

  private void takeOverLease(String identity) {
    await()
        .atMost(Duration.ofSeconds(5))
        .ignoreExceptionsMatching(
            e -> e instanceof KubernetesClientException kce && kce.getCode() == 409)
        .untilAsserted(
            () ->
                client
                    .leases()
                    .inNamespace(NAMESPACE)
                    .withName(LEASE_NAME)
                    .edit(
                        lease -> {
                          lease.getSpec().setHolderIdentity(identity);
                          lease.getSpec().setRenewTime(ZonedDateTime.now(ZoneOffset.UTC));
                          return lease;
                        }));
  }
}
