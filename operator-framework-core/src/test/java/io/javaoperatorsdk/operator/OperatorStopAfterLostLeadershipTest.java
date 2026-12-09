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
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.api.model.authorization.v1.ResourceRuleBuilder;
import io.fabric8.kubernetes.api.model.authorization.v1.SelfSubjectRulesReview;
import io.fabric8.kubernetes.api.model.authorization.v1.SubjectRulesReviewStatusBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.extended.leaderelection.LeaderCallbacks;
import io.fabric8.kubernetes.client.server.mock.EnableKubernetesMockClient;
import io.fabric8.kubernetes.client.server.mock.KubernetesMockServer;
import io.javaoperatorsdk.operator.api.config.LeaderElectionConfigurationBuilder;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;

import static io.javaoperatorsdk.operator.LeaderElectionManager.COORDINATION_GROUP;
import static io.javaoperatorsdk.operator.LeaderElectionManager.LEASES_RESOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@EnableKubernetesMockClient(crud = true)
class OperatorStopAfterLostLeadershipTest {

  private static final String NAMESPACE = "default";
  private static final String LEASE_NAME = "test-lease";
  private static final String IDENTITY = "this-replica";

  KubernetesClient client;
  KubernetesMockServer server;

  private Operator operator;
  private final BlockingReconciler reconciler = new BlockingReconciler();

  @AfterEach
  void tearDown() {
    reconciler.release.countDown();
    if (operator != null) {
      operator.stop();
    }
  }

  @Test
  void stopAfterLostLeadershipDoesNotWaitForInFlightReconciliations() throws Exception {
    startOperator(Duration.ofSeconds(30), true, null);
    var hookCompleted = new CountDownLatch(1);
    var hookMillis = new AtomicLong(-1);
    operator
        .getLeaderElectionManager()
        .setExitAction(
            status -> {
              var started = System.nanoTime();
              var hook = new Thread(operator::stop);
              hook.start();
              try {
                hook.join(15_000);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              if (!hook.isAlive()) {
                hookMillis.set(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
                hookCompleted.countDown();
              }
            });
    awaitReconciliationInFlight();

    takeOverLease("another-replica");

    assertThat(hookCompleted.await(15, TimeUnit.SECONDS))
        .as("shutdown hook calling stop() completes well before the termination timeout")
        .isTrue();
    assertThat(hookMillis.get()).isBetween(0L, 15_000L);
    assertThat(reconciler.interrupted.await(5, TimeUnit.SECONDS))
        .as("in-flight reconciliation was interrupted")
        .isTrue();
  }

  @Test
  void gracefulStopStillWaitsForInFlightReconciliationsUpToTheTimeout() throws Exception {
    startOperator(Duration.ofSeconds(2), true, null);
    awaitReconciliationInFlight();

    var started = System.nanoTime();
    operator.stop();
    var waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

    assertThat(waitedMillis).isGreaterThanOrEqualTo(1500);
    assertThat(reconciler.interrupted.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void stopStillWaitsForInFlightReconciliationsAfterLostLeadershipWhenExitIsTurnedOff()
      throws Exception {
    var stoppedLeading = new CountDownLatch(1);
    startOperator(
        Duration.ofSeconds(2),
        false,
        new LeaderCallbacks(() -> {}, stoppedLeading::countDown, leader -> {}));
    awaitReconciliationInFlight();
    takeOverLease("another-replica");
    assertThat(stoppedLeading.await(10, TimeUnit.SECONDS)).isTrue();
    assertThat(operator.getLeaderElectionManager().isExitRequested()).isFalse();

    var started = System.nanoTime();
    operator.stop();
    var waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

    assertThat(waitedMillis).isGreaterThanOrEqualTo(1500);
    assertThat(reconciler.interrupted.await(5, TimeUnit.SECONDS)).isTrue();
  }

  private void startOperator(
      Duration terminationTimeout, boolean exitOnStopLeading, LeaderCallbacks callbacks) {
    allowLeaseAccess();
    var leaderElection =
        LeaderElectionConfigurationBuilder.aLeaderElectionConfiguration(LEASE_NAME)
            .withLeaseNamespace(NAMESPACE)
            .withIdentity(IDENTITY)
            .withLeaseDuration(Duration.ofSeconds(3))
            .withRenewDeadline(Duration.ofSeconds(2))
            .withRetryPeriod(Duration.ofMillis(250))
            .withLeaderCallbacks(callbacks)
            .buildForTest(exitOnStopLeading);
    operator =
        new Operator(
            o ->
                o.withKubernetesClient(client)
                    .withLeaderElectionConfiguration(leaderElection)
                    .withReconciliationTerminationTimeout(terminationTimeout)
                    .withCloseClientOnStop(false));
    operator.register(reconciler);
    operator.start();
  }

  private void awaitReconciliationInFlight() throws InterruptedException {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(leaseHolder()).isEqualTo(IDENTITY));
    client
        .configMaps()
        .inNamespace(NAMESPACE)
        .resource(
            new ConfigMapBuilder().withNewMetadata().withName("blocking-cm").endMetadata().build())
        .create();
    assertThat(reconciler.started.await(10, TimeUnit.SECONDS)).isTrue();
  }

  private String leaseHolder() {
    var lease = client.leases().inNamespace(NAMESPACE).withName(LEASE_NAME).get();
    return lease == null ? null : lease.getSpec().getHolderIdentity();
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

  @ControllerConfiguration
  static class BlockingReconciler implements Reconciler<ConfigMap> {

    final CountDownLatch started = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    final CountDownLatch interrupted = new CountDownLatch(1);

    @Override
    public UpdateControl<ConfigMap> reconcile(ConfigMap resource, Context<ConfigMap> context) {
      started.countDown();
      try {
        release.await(60, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        interrupted.countDown();
        Thread.currentThread().interrupt();
      }
      return UpdateControl.noUpdate();
    }
  }
}
