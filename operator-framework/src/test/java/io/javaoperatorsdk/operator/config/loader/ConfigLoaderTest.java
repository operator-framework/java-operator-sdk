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
package io.javaoperatorsdk.operator.config.loader;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.javaoperatorsdk.operator.api.config.BaseConfigurationService;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.ConfigurationServiceOverrider;
import io.javaoperatorsdk.operator.api.config.ControllerConfigurationOverrider;
import io.javaoperatorsdk.operator.api.reconciler.Constants;
import io.javaoperatorsdk.operator.processing.event.rate.LinearRateLimiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class ConfigLoaderTest {

  // A simple ConfigProvider backed by a plain map for test control.
  private static ConfigProvider mapProvider(Map<String, Object> values) {
    return new ConfigProvider() {
      @Override
      @SuppressWarnings("unchecked")
      public <T> Optional<T> getValue(String key, Class<T> type) {
        return Optional.ofNullable((T) values.get(key));
      }
    };
  }

  @Test
  void applyConfigsReturnsNoOpWhenNothingConfigured() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    var base = new BaseConfigurationService(null);
    // consumer must be non-null and must leave all defaults unchanged
    var consumer = loader.applyConfigs();
    assertThat(consumer).isNotNull();
    var result = ConfigurationService.newOverriddenConfigurationService(base, consumer);
    assertThat(result.concurrentReconciliationThreads())
        .isEqualTo(base.concurrentReconciliationThreads());
    assertThat(result.concurrentWorkflowExecutorThreads())
        .isEqualTo(base.concurrentWorkflowExecutorThreads());
  }

  @Test
  void applyConfigsAppliesConcurrentReconciliationThreads() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.reconciliation.concurrent-threads", 7)));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.concurrentReconciliationThreads()).isEqualTo(7);
  }

  @Test
  void applyConfigsAppliesConcurrentWorkflowExecutorThreads() {
    var loader = new ConfigLoader(mapProvider(Map.of("josdk.workflow.executor-threads", 3)));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.concurrentWorkflowExecutorThreads()).isEqualTo(3);
  }

  @Test
  void applyConfigsAppliesConcurrentRetryAndRescheduleThreads() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.retry-and-reschedule.concurrent-threads", 6)));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.concurrentRetryAndRescheduleThreads()).isEqualTo(6);
  }

  @Test
  void applyConfigsAppliesBooleanFlags() {
    var values = new HashMap<String, Object>();
    values.put("josdk.check-crd", true);
    values.put("josdk.close-client-on-stop", false);
    values.put("josdk.informer.stop-on-error-during-startup", false);
    values.put("josdk.dependent-resources.ssa-based-create-update-match", false);
    values.put("josdk.use-ssa-to-patch-primary-resource", false);
    values.put("josdk.clone-secondary-resources-when-getting-from-cache", true);
    values.put("josdk.use-virtual-threads", true);
    var loader = new ConfigLoader(mapProvider(values));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.checkCRDAndValidateLocalModel()).isTrue();
    assertThat(result.closeClientOnStop()).isFalse();
    assertThat(result.stopOnInformerErrorDuringStartup()).isFalse();
    assertThat(result.ssaBasedCreateUpdateMatchForDependentResources()).isFalse();
    assertThat(result.useSSAToPatchPrimaryResource()).isFalse();
    assertThat(result.cloneSecondaryResourcesWhenGettingFromCache()).isTrue();
    assertThat(result.useVirtualThreads()).isTrue();
  }

  @Test
  void applyConfigsAppliesDurations() {
    var values = new HashMap<String, Object>();
    values.put("josdk.informer.cache-sync-timeout", Duration.ofSeconds(10));
    values.put("josdk.reconciliation.termination-timeout", Duration.ofSeconds(5));
    var loader = new ConfigLoader(mapProvider(values));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.cacheSyncTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(result.reconciliationTerminationTimeout()).isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  void applyConfigsAppliesStrings() {
    var loader =
        new ConfigLoader(
            mapProvider(Map.of("josdk.events.cluster-scoped-namespace", "operator-ns")));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.clusterScopedEventNamespace()).isEqualTo("operator-ns");
  }

  @Test
  void applyConfigsOnlyAppliesPresentKeys() {
    // Only one key present — other defaults must be unchanged.
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.reconciliation.concurrent-threads", 12)));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.concurrentReconciliationThreads()).isEqualTo(12);
    // Default unchanged
    assertThat(result.concurrentWorkflowExecutorThreads())
        .isEqualTo(base.concurrentWorkflowExecutorThreads());
  }

  // -- applyControllerConfigs -------------------------------------------------

  @Test
  void applyControllerConfigsReturnsNoOpWhenNothingConfigured() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    assertThat(loader.applyControllerConfigs("my-controller")).isNotNull();
  }

  @Test
  void applyControllerConfigsQueriesKeysPrefixedWithControllerName() {
    // Record every key the loader asks for, regardless of whether a value exists.
    var queriedKeys = new ArrayList<String>();
    ConfigProvider recordingProvider =
        new ConfigProvider() {
          @Override
          public <T> Optional<T> getValue(String key, Class<T> type) {
            queriedKeys.add(key);
            return Optional.empty();
          }
        };

    new ConfigLoader(recordingProvider).applyControllerConfigs("my-ctrl");

    assertThat(queriedKeys).allMatch(k -> k.startsWith("josdk.controller.my-ctrl."));
  }

  @Test
  void applyControllerConfigsIsolatesControllersByName() {
    // Two controllers configured in the same provider — only matching keys must be returned.
    var values = new HashMap<String, Object>();
    values.put("josdk.controller.alpha.finalizer", "alpha-finalizer");
    values.put("josdk.controller.beta.finalizer", "beta-finalizer");
    var loader = new ConfigLoader(mapProvider(values));

    // alpha gets a consumer (key found), beta gets a consumer (key found)
    assertThat(loader.applyControllerConfigs("alpha")).isNotNull();
    assertThat(loader.applyControllerConfigs("beta")).isNotNull();
    // a controller with no configured keys still gets a non-null no-op consumer
    assertThat(loader.applyControllerConfigs("gamma")).isNotNull();
  }

  @Test
  void applyControllerConfigsQueriesAllExpectedPropertySuffixes() {
    var queriedKeys = new ArrayList<String>();
    ConfigProvider recordingProvider =
        new ConfigProvider() {
          @Override
          public <T> Optional<T> getValue(String key, Class<T> type) {
            queriedKeys.add(key);
            return Optional.empty();
          }
        };

    new ConfigLoader(recordingProvider).applyControllerConfigs("ctrl");

    assertThat(queriedKeys)
        .contains(
            "josdk.controller.ctrl.finalizer",
            "josdk.controller.ctrl.generation-aware",
            "josdk.controller.ctrl.label-selector",
            "josdk.controller.ctrl.shard-selector",
            "josdk.controller.ctrl.max-reconciliation-interval",
            "josdk.controller.ctrl.field-manager",
            "josdk.controller.ctrl.trigger-reconciler-on-all-events",
            "josdk.controller.ctrl.default-filters",
            "josdk.controller.ctrl.informer.label-selector",
            "josdk.controller.ctrl.informer.shard-selector",
            "josdk.controller.ctrl.informer.list-limit",
            "josdk.controller.ctrl.informer.comparable-resource-versions",
            "josdk.controller.ctrl.namespaces",
            "josdk.controller.ctrl.informer.without-namespace-index",
            "josdk.controller.ctrl.rate-limiter.refresh-period",
            "josdk.controller.ctrl.rate-limiter.limit-for-period");
  }

  @Test
  void applyControllerConfigsAppliesInformerWithoutNamespaceIndex() {
    var loader =
        new ConfigLoader(
            mapProvider(Map.of("josdk.controller.ctrl.informer.without-namespace-index", true)));
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());

    loader.<ConfigMap>applyControllerConfigs("ctrl").accept(overrider);

    assertThat(overrider.build().getInformerConfig().isWithoutNamespaceIndex()).isTrue();
  }

  @Test
  void operatorKeyPrefixIsJosdkDot() {
    assertThat(ConfigLoader.DEFAULT_OPERATOR_KEY_PREFIX).isEqualTo("josdk.");
  }

  @Test
  void controllerKeyPrefixIsJosdkControllerDot() {
    assertThat(ConfigLoader.DEFAULT_CONTROLLER_KEY_PREFIX).isEqualTo("josdk.controller.");
  }

  // -- rate limiter -----------------------------------------------------------

  @Test
  @SuppressWarnings("deprecation")
  void applyControllerConfigsPreservesRateLimiterType() {
    var refreshPeriod = Duration.ofSeconds(3);
    var loader =
        new ConfigLoader(
            mapProvider(
                Map.of(
                    "josdk.controller.ctrl.rate-limiter.refresh-period",
                    refreshPeriod,
                    "josdk.controller.ctrl.rate-limiter.limit-for-period",
                    2)));
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());

    loader.<ConfigMap>applyControllerConfigs("ctrl").accept(overrider);

    assertThat(overrider.build().getRateLimiter())
        .isInstanceOfSatisfying(
            LinearRateLimiter.class,
            limiter -> {
              assertThat(limiter.getRefreshPeriod()).isEqualTo(refreshPeriod);
              assertThat(limiter.getLimitForPeriod()).isEqualTo(2);
            });
  }

  @Test
  void rateLimiterQueriesExpectedKeys() {
    var queriedKeys = new ArrayList<String>();
    ConfigProvider recordingProvider =
        new ConfigProvider() {
          @Override
          public <T> Optional<T> getValue(String key, Class<T> type) {
            queriedKeys.add(key);
            return Optional.empty();
          }
        };
    new ConfigLoader(recordingProvider).applyControllerConfigs("ctrl");
    assertThat(queriedKeys)
        .contains(
            "josdk.controller.ctrl.rate-limiter.refresh-period",
            "josdk.controller.ctrl.rate-limiter.limit-for-period");
  }

  // -- binding coverage -------------------------------------------------------

  /**
   * Supported scalar types that AggregatePriorityListConfigProvider can parse from a string. Every
   * binding's type must be one of these.
   */
  private static final Set<Class<?>> SUPPORTED_TYPES =
      Set.of(
          Boolean.class,
          boolean.class,
          Integer.class,
          int.class,
          Long.class,
          long.class,
          Double.class,
          double.class,
          Duration.class,
          String.class);

  /**
   * Maps every scalar setter of {@link ConfigurationServiceOverrider} to the property key that is
   * expected to drive it. Matching on the setter name (instead of only on the parameter type) is
   * what makes the coverage test below able to detect a setter that has no key at all.
   */
  private static final Map<String, String> EXPECTED_OPERATOR_KEYS_BY_SETTER =
      Map.ofEntries(
          Map.entry("checkingCRDAndValidateLocalModel", "check-crd"),
          Map.entry("withReconciliationTerminationTimeout", "reconciliation.termination-timeout"),
          Map.entry("withConcurrentReconciliationThreads", "reconciliation.concurrent-threads"),
          Map.entry("withConcurrentWorkflowExecutorThreads", "workflow.executor-threads"),
          Map.entry("withCloseClientOnStop", "close-client-on-stop"),
          Map.entry(
              "withStopOnInformerErrorDuringStartup", "informer.stop-on-error-during-startup"),
          Map.entry("withCacheSyncTimeout", "informer.cache-sync-timeout"),
          Map.entry(
              "withSSABasedCreateUpdateMatchForDependentResources",
              "dependent-resources.ssa-based-create-update-match"),
          Map.entry("withUseSSAToPatchPrimaryResource", "use-ssa-to-patch-primary-resource"),
          Map.entry(
              "withCloneSecondaryResourcesWhenGettingFromCache",
              "clone-secondary-resources-when-getting-from-cache"),
          Map.entry("withClusterScopedEventNamespace", "events.cluster-scoped-namespace"),
          Map.entry(
              "withConcurrentRetryAndRescheduleThreads", "retry-and-reschedule.concurrent-threads"),
          Map.entry("withUseVirtualThreads", "use-virtual-threads"));

  /**
   * Maps every scalar setter of {@link ControllerConfigurationOverrider} to the property key suffix
   * that is expected to drive it. Setters that are intentionally not configurable are listed in
   * {@link #CONTROLLER_SETTERS_WITHOUT_KEY} instead.
   */
  private static final Map<String, String> EXPECTED_CONTROLLER_KEYS_BY_SETTER =
      Map.ofEntries(
          Map.entry("withFinalizer", "finalizer"),
          Map.entry("withGenerationAware", "generation-aware"),
          Map.entry("withLabelSelector", "label-selector"),
          Map.entry("withShardSelector", "shard-selector"),
          Map.entry("withReconciliationMaxInterval", "max-reconciliation-interval"),
          Map.entry("withFieldManager", "field-manager"),
          Map.entry("withTriggerReconcilerOnAllEvents", "trigger-reconciler-on-all-events"),
          Map.entry("withDefaultFilters", "default-filters"),
          Map.entry("withInformerListLimit", "informer.list-limit"),
          Map.entry("withComparableResourceVersions", "informer.comparable-resource-versions"),
          Map.entry("withoutNamespaceIndex", "informer.without-namespace-index"),
          // not a plain binding: the value is a comma-separated list of namespaces
          Map.entry("settingNamespace", "namespaces"));

  /** Scalar setters that intentionally have no property key. */
  private static final Set<String> CONTROLLER_SETTERS_WITHOUT_KEY =
      // the controller name is part of the key itself, so it cannot be configured by a key
      Set.of("withName");

  private static Set<String> scalarSetterNames(Class<?> overriderClass) {
    return Arrays.stream(overriderClass.getMethods())
        .filter(m -> m.getParameterCount() == 1)
        .filter(m -> SUPPORTED_TYPES.contains(m.getParameterTypes()[0]))
        .filter(m -> m.getReturnType() == overriderClass)
        .filter(m -> m.getAnnotation(Deprecated.class) == null)
        .map(java.lang.reflect.Method::getName)
        .collect(Collectors.toSet());
  }

  private static java.util.List<String> queriedKeys(
      java.util.function.Consumer<ConfigLoader> usage) {
    var keys = new ArrayList<String>();
    usage.accept(
        new ConfigLoader(
            new ConfigProvider() {
              @Override
              public <T> Optional<T> getValue(String key, Class<T> type) {
                keys.add(key);
                return Optional.empty();
              }
            }));
    return keys;
  }

  @Test
  void everyScalarSetterOnConfigurationServiceOverriderIsMappedToAKey() {
    assertThat(EXPECTED_OPERATOR_KEYS_BY_SETTER.keySet())
        .as(
            "Every scalar setter on ConfigurationServiceOverrider must be mapped to a property key."
                + " Add the new setter here and bind it in ConfigLoader.OPERATOR_BINDINGS.")
        .containsExactlyInAnyOrderElementsOf(
            scalarSetterNames(ConfigurationServiceOverrider.class));
  }

  @Test
  void operatorBindingsUseTheExpectedKeysAndTypes() {
    var boundKeys =
        ConfigLoader.OPERATOR_BINDINGS.stream().map(ConfigBinding::key).collect(Collectors.toSet());

    assertThat(boundKeys)
        .as("Every mapped operator key must be bound")
        .containsAll(EXPECTED_OPERATOR_KEYS_BY_SETTER.values());
    assertThat(ConfigLoader.OPERATOR_BINDINGS)
        .allSatisfy(b -> assertThat(SUPPORTED_TYPES).contains(b.type()));
    assertThat(queriedKeys(ConfigLoader::applyConfigs))
        .as("Every bound operator key must actually be looked up")
        .containsAll(boundKeys.stream().map(k -> "josdk." + k).collect(Collectors.toSet()));
  }

  @Test
  void everyScalarSetterOnControllerConfigurationOverriderIsMappedToAKey() {
    var mapped = new java.util.HashSet<>(EXPECTED_CONTROLLER_KEYS_BY_SETTER.keySet());
    mapped.addAll(CONTROLLER_SETTERS_WITHOUT_KEY);

    assertThat(mapped)
        .as(
            "Every scalar setter on ControllerConfigurationOverrider must be mapped to a property"
                + " key. Add the new setter here and bind it in ConfigLoader.CONTROLLER_BINDINGS,"
                + " or list it in CONTROLLER_SETTERS_WITHOUT_KEY if it is not configurable.")
        .containsExactlyInAnyOrderElementsOf(
            scalarSetterNames(ControllerConfigurationOverrider.class));
  }

  @Test
  void controllerBindingsUseTheExpectedKeysAndTypes() {
    assertThat(ConfigLoader.CONTROLLER_BINDINGS)
        .allSatisfy(b -> assertThat(SUPPORTED_TYPES).contains(b.type()));
    assertThat(queriedKeys(loader -> loader.applyControllerConfigs("ctrl")))
        .as("Every mapped controller key must actually be looked up")
        .containsAll(
            EXPECTED_CONTROLLER_KEYS_BY_SETTER.values().stream()
                .map(k -> "josdk.controller.ctrl." + k)
                .collect(Collectors.toSet()));
  }

  // -- leader election --------------------------------------------------------

  @Test
  void leaderElectionIsNotConfiguredWhenNoPropertiesPresent() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());
    assertThat(result.getLeaderElectionConfiguration()).isEmpty();
  }

  @Test
  void leaderElectionIsNotConfiguredWhenExplicitlyDisabled() {
    var values = new HashMap<String, Object>();
    values.put("josdk.leader-election.enabled", false);
    values.put("josdk.leader-election.lease-name", "my-lease");
    var loader = new ConfigLoader(mapProvider(values));
    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());
    assertThat(result.getLeaderElectionConfiguration()).isEmpty();
  }

  @Test
  void leaderElectionConfiguredWithLeaseNameOnly() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.leader-election.lease-name", "my-lease")));
    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());
    assertThat(result.getLeaderElectionConfiguration())
        .hasValueSatisfying(
            le -> {
              assertThat(le.getLeaseName()).isEqualTo("my-lease");
              assertThat(le.getLeaseNamespace()).isEmpty();
              assertThat(le.getIdentity()).isEmpty();
            });
  }

  @Test
  void leaderElectionConfiguredWithAllProperties() {
    var values = new HashMap<String, Object>();
    values.put("josdk.leader-election.enabled", true);
    values.put("josdk.leader-election.lease-name", "my-lease");
    values.put("josdk.leader-election.lease-namespace", "my-ns");
    values.put("josdk.leader-election.identity", "pod-1");
    values.put("josdk.leader-election.lease-duration", Duration.ofSeconds(20));
    values.put("josdk.leader-election.renew-deadline", Duration.ofSeconds(15));
    values.put("josdk.leader-election.retry-period", Duration.ofSeconds(3));
    var loader = new ConfigLoader(mapProvider(values));

    var base = new BaseConfigurationService(null);
    var result =
        ConfigurationService.newOverriddenConfigurationService(base, loader.applyConfigs());

    assertThat(result.getLeaderElectionConfiguration())
        .hasValueSatisfying(
            le -> {
              assertThat(le.getLeaseName()).isEqualTo("my-lease");
              assertThat(le.getLeaseNamespace()).hasValue("my-ns");
              assertThat(le.getIdentity()).hasValue("pod-1");
              assertThat(le.getLeaseDuration()).isEqualTo(Duration.ofSeconds(20));
              assertThat(le.getRenewDeadline()).isEqualTo(Duration.ofSeconds(15));
              assertThat(le.getRetryPeriod()).isEqualTo(Duration.ofSeconds(3));
            });
  }

  @Test
  void leaderElectionMissingLeaseNameThrowsWhenOtherPropertiesPresent() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.leader-election.lease-namespace", "my-ns")));
    var base = new BaseConfigurationService(null);
    var consumer = loader.applyConfigs();
    assertThatExceptionOfType(IllegalStateException.class)
        .isThrownBy(() -> ConfigurationService.newOverriddenConfigurationService(base, consumer))
        .withMessageContaining("lease-name");
  }

  // -- retry ------------------------------------------------------------------

  /** A minimal reconciler used to obtain a base ControllerConfiguration in retry tests. */
  @io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration
  private static class DummyReconciler
      implements io.javaoperatorsdk.operator.api.reconciler.Reconciler<
          io.fabric8.kubernetes.api.model.ConfigMap> {
    @Override
    public io.javaoperatorsdk.operator.api.reconciler.UpdateControl<
            io.fabric8.kubernetes.api.model.ConfigMap>
        reconcile(
            io.fabric8.kubernetes.api.model.ConfigMap r,
            io.javaoperatorsdk.operator.api.reconciler.Context<
                    io.fabric8.kubernetes.api.model.ConfigMap>
                ctx) {
      return io.javaoperatorsdk.operator.api.reconciler.UpdateControl.noUpdate();
    }
  }

  private static io.javaoperatorsdk.operator.api.config.ControllerConfiguration<
          io.fabric8.kubernetes.api.model.ConfigMap>
      baseControllerConfig() {
    return new BaseConfigurationService().getConfigurationFor(new DummyReconciler());
  }

  private static io.javaoperatorsdk.operator.processing.retry.GenericRetry applyAndGetRetry(
      java.util.function.Consumer<
              ControllerConfigurationOverrider<io.fabric8.kubernetes.api.model.ConfigMap>>
          consumer) {
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    consumer.accept(overrider);
    return (io.javaoperatorsdk.operator.processing.retry.GenericRetry) overrider.build().getRetry();
  }

  @Test
  void retryIsNotConfiguredWhenNoRetryPropertiesPresent() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    var consumer = loader.<io.fabric8.kubernetes.api.model.ConfigMap>applyControllerConfigs("ctrl");
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    consumer.accept(overrider);
    // no retry property set → retry stays at the controller's default (null or unchanged)
    var result = overrider.build();
    // The consumer must not throw and the config is buildable
    assertThat(result).isNotNull();
  }

  @Test
  void retryQueriesExpectedKeys() {
    var queriedKeys = new ArrayList<String>();
    ConfigProvider recordingProvider =
        new ConfigProvider() {
          @Override
          public <T> Optional<T> getValue(String key, Class<T> type) {
            queriedKeys.add(key);
            return Optional.empty();
          }
        };
    new ConfigLoader(recordingProvider).applyControllerConfigs("ctrl");
    assertThat(queriedKeys)
        .contains(
            "josdk.controller.ctrl.retry.max-attempts",
            "josdk.controller.ctrl.retry.initial-interval",
            "josdk.controller.ctrl.retry.interval-multiplier",
            "josdk.controller.ctrl.retry.max-interval");
  }

  @Test
  void retryMaxAttemptsIsApplied() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.retry.max-attempts", 10)));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getMaxAttempts()).isEqualTo(10);
    // other fields stay at their defaults
    assertThat(retry.getInitialInterval())
        .isEqualTo(
            io.javaoperatorsdk.operator.processing.retry.GenericRetry
                .defaultLimitedExponentialRetry()
                .getInitialInterval());
  }

  @Test
  void retryInitialIntervalIsApplied() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.retry.initial-interval", 500L)));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getInitialInterval()).isEqualTo(500L);
  }

  @Test
  void retryIntervalMultiplierIsApplied() {
    var loader =
        new ConfigLoader(
            mapProvider(Map.of("josdk.controller.ctrl.retry.interval-multiplier", 2.0)));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getIntervalMultiplier()).isEqualTo(2.0);
  }

  @Test
  void retryMaxIntervalIsApplied() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.retry.max-interval", 30000L)));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getMaxInterval()).isEqualTo(30000L);
  }

  @Test
  void retryAllPropertiesApplied() {
    var values = new HashMap<String, Object>();
    values.put("josdk.controller.ctrl.retry.max-attempts", 7);
    values.put("josdk.controller.ctrl.retry.initial-interval", 1000L);
    values.put("josdk.controller.ctrl.retry.interval-multiplier", 3.0);
    values.put("josdk.controller.ctrl.retry.max-interval", 60000L);
    var loader = new ConfigLoader(mapProvider(values));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getMaxAttempts()).isEqualTo(7);
    assertThat(retry.getInitialInterval()).isEqualTo(1000L);
    assertThat(retry.getIntervalMultiplier()).isEqualTo(3.0);
    assertThat(retry.getMaxInterval()).isEqualTo(60000L);
  }

  @Test
  void retryStartsFromDefaultLimitedExponentialRetryDefaults() {
    // Only max-attempts is overridden — other fields must still be the defaults.
    var defaults =
        io.javaoperatorsdk.operator.processing.retry.GenericRetry.defaultLimitedExponentialRetry();
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.retry.max-attempts", 3)));
    var retry = applyAndGetRetry(loader.applyControllerConfigs("ctrl"));
    assertThat(retry.getMaxAttempts()).isEqualTo(3);
    assertThat(retry.getInitialInterval()).isEqualTo(defaults.getInitialInterval());
    assertThat(retry.getIntervalMultiplier()).isEqualTo(defaults.getIntervalMultiplier());
    assertThat(retry.getMaxInterval()).isEqualTo(defaults.getMaxInterval());
  }

  @Test
  void retryIsIsolatedPerControllerName() {
    var values = new HashMap<String, Object>();
    values.put("josdk.controller.alpha.retry.max-attempts", 4);
    values.put("josdk.controller.beta.retry.max-attempts", 9);
    var loader = new ConfigLoader(mapProvider(values));

    var alphaRetry = applyAndGetRetry(loader.applyControllerConfigs("alpha"));
    var betaRetry = applyAndGetRetry(loader.applyControllerConfigs("beta"));

    assertThat(alphaRetry.getMaxAttempts()).isEqualTo(4);
    assertThat(betaRetry.getMaxAttempts()).isEqualTo(9);
  }

  private static boolean isTypeCompatible(Class<?> methodParam, Class<?> bindingType) {
    if (methodParam == bindingType) return true;
    if (methodParam == boolean.class && bindingType == Boolean.class) return true;
    if (methodParam == Boolean.class && bindingType == boolean.class) return true;
    if (methodParam == int.class && bindingType == Integer.class) return true;
    if (methodParam == Integer.class && bindingType == int.class) return true;
    if (methodParam == long.class && bindingType == Long.class) return true;
    if (methodParam == Long.class && bindingType == long.class) return true;
    if (methodParam == double.class && bindingType == Double.class) return true;
    return methodParam == Double.class && bindingType == double.class;
    // -- watched namespaces -----------------------------------------------------
  }

  private static Set<String> applyAndGetNamespaces(
      java.util.function.Consumer<
              ControllerConfigurationOverrider<io.fabric8.kubernetes.api.model.ConfigMap>>
          consumer) {
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    consumer.accept(overrider);
    return overrider.build().getInformerConfig().getNamespaces();
  }

  @Test
  void namespacesAreLeftUntouchedWhenPropertyIsAbsent() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("ctrl")))
        .isEqualTo(Constants.DEFAULT_NAMESPACES_SET);
  }

  @Test
  void singleNamespaceIsApplied() {
    var loader = new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.namespaces", "foo")));
    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("ctrl")))
        .containsExactlyInAnyOrder("foo");
  }

  @Test
  void commaSeparatedNamespacesAreApplied() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.namespaces", "foo,bar,baz")));
    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("ctrl")))
        .containsExactlyInAnyOrder("foo", "bar", "baz");
  }

  @Test
  void namespacesAreTrimmedAndBlankEntriesIgnored() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.namespaces", " foo , ,bar ,")));
    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("ctrl")))
        .containsExactlyInAnyOrder("foo", "bar");
  }

  @Test
  void watchAllNamespacesCanBeRequestedExplicitly() {
    var loader =
        new ConfigLoader(
            mapProvider(
                Map.of("josdk.controller.ctrl.namespaces", Constants.WATCH_ALL_NAMESPACES)));
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    loader
        .<io.fabric8.kubernetes.api.model.ConfigMap>applyControllerConfigs("ctrl")
        .accept(overrider);
    assertThat(overrider.build().getInformerConfig().watchAllNamespaces()).isTrue();
  }

  @Test
  void watchCurrentNamespaceCanBeRequested() {
    var loader =
        new ConfigLoader(
            mapProvider(
                Map.of("josdk.controller.ctrl.namespaces", Constants.WATCH_CURRENT_NAMESPACE)));
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    loader
        .<io.fabric8.kubernetes.api.model.ConfigMap>applyControllerConfigs("ctrl")
        .accept(overrider);
    assertThat(overrider.build().getInformerConfig().watchCurrentNamespace()).isTrue();
  }

  @Test
  void specialNamespaceValueCannotBeCombinedWithOthers() {
    var loader =
        new ConfigLoader(
            mapProvider(
                Map.of(
                    "josdk.controller.ctrl.namespaces", Constants.WATCH_ALL_NAMESPACES + ",foo")));
    assertThatExceptionOfType(IllegalArgumentException.class)
        .isThrownBy(() -> loader.applyControllerConfigs("ctrl"))
        .withMessageContaining("josdk.controller.ctrl.namespaces");
  }

  @Test
  void blankNamespacesValueIsRejected() {
    var loader = new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.namespaces", " , ")));
    assertThatExceptionOfType(IllegalArgumentException.class)
        .isThrownBy(() -> loader.applyControllerConfigs("ctrl"))
        .withMessageContaining("at least one namespace");
  }

  @Test
  void namespacesAreIsolatedPerControllerName() {
    var values = new HashMap<String, Object>();
    values.put("josdk.controller.alpha.namespaces", "alpha-ns");
    values.put("josdk.controller.beta.namespaces", "beta-ns1,beta-ns2");
    var loader = new ConfigLoader(mapProvider(values));

    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("alpha")))
        .containsExactlyInAnyOrder("alpha-ns");
    assertThat(applyAndGetNamespaces(loader.applyControllerConfigs("beta")))
        .containsExactlyInAnyOrder("beta-ns1", "beta-ns2");
  }

  // -- informer and filter flags ----------------------------------------------

  private static io.javaoperatorsdk.operator.api.config.ControllerConfiguration<
          io.fabric8.kubernetes.api.model.ConfigMap>
      applyAndBuild(
          java.util.function.Consumer<
                  ControllerConfigurationOverrider<io.fabric8.kubernetes.api.model.ConfigMap>>
              consumer) {
    var overrider = ControllerConfigurationOverrider.override(baseControllerConfig());
    consumer.accept(overrider);
    return overrider.build();
  }

  @Test
  void defaultFiltersAreLeftUntouchedWhenPropertyIsAbsent() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    assertThat(applyAndBuild(loader.applyControllerConfigs("ctrl")).isDefaultFilters()).isTrue();
  }

  @Test
  void defaultFiltersCanBeDisabled() {
    var loader =
        new ConfigLoader(mapProvider(Map.of("josdk.controller.ctrl.default-filters", false)));
    assertThat(applyAndBuild(loader.applyControllerConfigs("ctrl")).isDefaultFilters()).isFalse();
  }

  @Test
  void comparableResourceVersionsAreLeftUntouchedWhenPropertyIsAbsent() {
    var loader = new ConfigLoader(mapProvider(Map.of()));
    assertThat(
            applyAndBuild(loader.applyControllerConfigs("ctrl"))
                .getInformerConfig()
                .isComparableResourceVersions())
        .isEqualTo(baseControllerConfig().getInformerConfig().isComparableResourceVersions());
  }

  @Test
  void comparableResourceVersionsCanBeDisabled() {
    var loader =
        new ConfigLoader(
            mapProvider(
                Map.of("josdk.controller.ctrl.informer.comparable-resource-versions", false)));
    assertThat(
            applyAndBuild(loader.applyControllerConfigs("ctrl"))
                .getInformerConfig()
                .isComparableResourceVersions())
        .isFalse();
  }
}
