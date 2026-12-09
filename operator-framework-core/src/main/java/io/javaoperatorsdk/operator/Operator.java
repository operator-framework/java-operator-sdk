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
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.Version;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.ConfigurationServiceOverrider;
import io.javaoperatorsdk.operator.api.config.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.config.ControllerConfigurationOverrider;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.processing.Controller;
import io.javaoperatorsdk.operator.processing.LifecycleAware;

@SuppressWarnings("rawtypes")
public class Operator implements LifecycleAware {
  private static final Logger log = LoggerFactory.getLogger(Operator.class);

  private ControllerManager controllerManager;
  private LeaderElectionManager leaderElectionManager;
  private ConfigurationService configurationService;
  private volatile boolean started = false;
  private final AtomicBoolean shutdownHookInstalled = new AtomicBoolean(false);
  private final AtomicReference<Thread> keepAliveThread = new AtomicReference<>();

  public Operator() {
    init(initConfigurationService(null, null), true);
  }

  Operator(KubernetesClient kubernetesClient) {
    init(initConfigurationService(kubernetesClient, null), false);
  }

  /**
   * Creates an Operator based on the configuration provided by the specified {@link
   * ConfigurationService}. If you intend to use different values than the default, you use {@link
   * Operator#Operator(Consumer)} instead to override the default with your intended setup.
   *
   * @param configurationService a {@link ConfigurationService} providing the configuration for the
   *     operator
   */
  public Operator(ConfigurationService configurationService) {
    init(configurationService, false);
  }

  /**
   * Creates an Operator overriding the default configuration with the values provided by the
   * specified {@link ConfigurationServiceOverrider}.
   *
   * @param overrider a {@link ConfigurationServiceOverrider} consumer used to override the default
   *     {@link ConfigurationService} values
   */
  public Operator(Consumer<ConfigurationServiceOverrider> overrider) {
    init(initConfigurationService(null, overrider), false);
  }

  /**
   * In a deferred initialization scenario, the default constructor will typically be called to
   * create a proxy instance, usually to be replaced at some later time when the dependents (in this
   * case the ConfigurationService instance) are available. In this situation, we want to make it
   * possible to not perform the initialization steps directly so this implementation makes it
   * possible to not crash when a null ConfigurationService is passed only if deferred
   * initialization is allowed
   *
   * @param configurationService the potentially {@code null} {@link ConfigurationService} to use
   *     for this operator
   * @param allowDeferredInit whether or not deferred initialization of the configuration service is
   *     allowed
   * @throws IllegalStateException if the specified configuration service is {@code null} but
   *     deferred initialization is not allowed
   */
  private void init(ConfigurationService configurationService, boolean allowDeferredInit) {
    if (configurationService == null) {
      if (!allowDeferredInit) {
        throw new IllegalStateException(
            "Deferred initialization of ConfigurationService is not allowed");
      }
    } else {
      this.configurationService = configurationService;

      final var executorServiceManager = configurationService.getExecutorServiceManager();
      controllerManager = new ControllerManager(executorServiceManager);

      leaderElectionManager = new LeaderElectionManager(controllerManager, configurationService);
    }
  }

  /**
   * Overridable by subclasses to enable deferred configuration, useful to avoid unneeded processing
   * in injection scenarios, typically returning {@code null} here instead of performing any
   * configuration
   *
   * @param client a potentially {@code null} {@link KubernetesClient} to initialize the operator's
   *     {@link ConfigurationService} with
   * @param overrider a potentially {@code null} {@link ConfigurationServiceOverrider} consumer to
   *     override the default {@link ConfigurationService} with
   * @return a ready to use {@link ConfigurationService} using values provided by the specified
   *     overrides and kubernetes client, if provided or {@code null} in case deferred
   *     initialization is possible, in which case it is up to the extension to ensure that the
   *     {@link ConfigurationService} is properly set before the operator instance is used
   */
  protected ConfigurationService initConfigurationService(
      KubernetesClient client, Consumer<ConfigurationServiceOverrider> overrider) {
    if (client != null) {
      Consumer<ConfigurationServiceOverrider> bindClient = o -> o.withKubernetesClient(client);
      overrider = overrider == null ? bindClient : overrider.andThen(bindClient);
    }
    return ConfigurationService.newOverriddenConfigurationService(overrider);
  }

  /**
   * Adds a JVM shutdown hook that automatically calls {@link #stop()} when the application shuts
   * down. The shutdown timeout used while waiting for in-flight reconciliations to complete is
   * taken from {@link
   * io.javaoperatorsdk.operator.api.config.ConfigurationService#reconciliationTerminationTimeout()}.
   * Configure it via {@link
   * io.javaoperatorsdk.operator.api.config.ConfigurationServiceOverrider#withReconciliationTerminationTimeout(Duration)
   * ConfigurationServiceOverrider#withReconciliationTerminationTimeout(Duration)}.
   *
   * <p>The hook is registered regardless of whether leader election is enabled. It is safe when the
   * hook runs after the operator lost the leadership and requested the JVM to exit: the exit runs
   * on its own thread, so {@link #stop()} is not blocked by the leader election.
   *
   * <p>A graceful stop does not release the leader-election lease: it is not released on cancel, so
   * a standby replica takes over once the lease expires.
   *
   * <p><b>NOTE:</b> You may also want to tune the Pod's {@code terminationGracePeriodSeconds} to be
   * at least as long as the configured {@code reconciliationTerminationTimeout}, plus a small
   * buffer for the rest of the shutdown sequence (stopping the leader election and closing the
   * Kubernetes client). If the grace period elapses before {@link #stop()} returns, the kubelet
   * sends {@code SIGKILL} and in-flight reconciliations are abandoned.
   */
  public void installShutdownHook() {
    if (shutdownHookInstalled.compareAndSet(false, true)) {
      Runtime.getRuntime().addShutdownHook(new Thread(this::stop));
    }
  }

  /**
   * Adds a shutdown hook that automatically calls {@link #stop()} when the app shuts down. Note
   * that graceful shutdown is usually not needed, but some {@link Reconciler} implementations might
   * require it.
   *
   * <p>Note that you might want to tune "terminationGracePeriodSeconds" for the Pod running the
   * controller.
   *
   * @param gracefulShutdownTimeout ignored, configure {@link
   *     ConfigurationService#reconciliationTerminationTimeout()} instead
   * @deprecated Use {@link #installShutdownHook()} instead
   */
  @Deprecated(forRemoval = true)
  @SuppressWarnings("unused")
  public void installShutdownHook(Duration gracefulShutdownTimeout) {
    installShutdownHook();
  }

  /**
   * Keeps the JVM running until this operator is stopped, by starting a non-daemon thread that does
   * nothing but wait. This is useful when the {@code main} method of the application returns after
   * starting the operator and nothing else keeps the JVM alive, for example when the threads of the
   * operator are all daemon threads, as is the case with virtual threads.
   *
   * <p>It can be called before or after {@link #start()}, and calling it again while the thread is
   * already running has no effect. The thread ends when {@link #stop()} is called, so the operator
   * can be stopped from a shutdown hook, see {@link #installShutdownHook()}.
   */
  public void keepAlive() {
    var thread =
        new Thread(
            () -> {
              while (!Thread.currentThread().isInterrupted()) {
                LockSupport.park();
              }
            },
            "josdk-keep-alive");
    thread.setDaemon(false);
    if (keepAliveThread.compareAndSet(null, thread)) {
      thread.start();
    }
  }

  private void stopKeepAlive() {
    var thread = keepAliveThread.getAndSet(null);
    if (thread != null) {
      thread.interrupt();
    }
  }

  LeaderElectionManager getLeaderElectionManager() {
    return leaderElectionManager;
  }

  public KubernetesClient getKubernetesClient() {
    return configurationService.getKubernetesClient();
  }

  /**
   * Finishes the operator startup process. This is mostly used in injection-aware applications
   * where there is no obvious entrypoint to the application which can trigger the injection process
   * and start the cluster monitoring processes.
   */
  public synchronized void start() {
    try {
      if (started) {
        return;
      }
      controllerManager.shouldStart();
      final var version = configurationService.getVersion();
      log.info(
          "Operator SDK {} (commit: {}) built on {} starting...",
          version.getSdkVersion(),
          version.getCommit(),
          version.getBuiltTime());
      final var clientVersion = Version.clientVersion();
      log.info("Client version: {}", clientVersion);

      // need to create new thread pools if we're restarting because they've been shut down when we
      // previously stopped
      configurationService.getExecutorServiceManager().start(configurationService);

      // first start the controller manager before leader election,
      // the leader election would start subsequently the processor if on
      controllerManager.start(!leaderElectionManager.isLeaderElectionEnabled());
      leaderElectionManager.start();
      started = true;
    } catch (Exception e) {
      stop();
      throw new OperatorException("Error starting operator", e);
    }
  }

  /**
   * Stops the operator and releases its resources. The shutdown sequence is:
   *
   * <ol>
   *   <li>Stop the controller manager, halting reconciliation of all registered controllers.
   *   <li>Stop the executor service manager, waiting up to {@link
   *       io.javaoperatorsdk.operator.api.config.ConfigurationService#reconciliationTerminationTimeout()}
   *       for in-flight reconciliations to complete. This wait is skipped when the operator lost
   *       the leadership and requested the JVM to exit: in-flight reconciliations are interrupted
   *       instead of waited for. A reconciliation that ignores the interrupt keeps running until
   *       the JVM exits.
   *   <li>Stop the leader-election manager, cancelling the leader-election future. The lease is not
   *       released, a standby replica takes over once it expires.
   *   <li>Close the {@link KubernetesClient} if {@link
   *       io.javaoperatorsdk.operator.api.config.ConfigurationService#closeClientOnStop()} is
   *       {@code true} (the default).
   * </ol>
   *
   * <p>It is safe to call this method from a JVM shutdown hook (see {@link #installShutdownHook()})
   * in both orders. If this replica lost the leadership first, the exit it requested runs on a
   * dedicated thread, so it does not block the leader election and this method completes. If this
   * method runs first, the later end of the leadership requests no exit.
   *
   * <p>If the operator was never successfully started, this method only stops the executor service
   * manager so that no thread pools are leaked.
   *
   * @throws OperatorException if an error occurs during shutdown
   */
  @Override
  public void stop() throws OperatorException {
    stopKeepAlive();
    Duration reconciliationTerminationTimeout =
        configurationService.reconciliationTerminationTimeout();

    if (!started) {
      // Always stop the executor service manager to prevent dangling threads,
      // even if the operator didn't fully start
      configurationService.getExecutorServiceManager().stop(reconciliationTerminationTimeout);

      return;
    }
    log.info(
        "Operator SDK {} is shutting down...", configurationService.getVersion().getSdkVersion());
    controllerManager.stop();

    if (leaderElectionManager.isExitRequested()) {
      log.info("Leadership was lost, not waiting for in-flight reconciliations to complete.");
      reconciliationTerminationTimeout = Duration.ZERO;
    }
    configurationService.getExecutorServiceManager().stop(reconciliationTerminationTimeout);
    leaderElectionManager.stop();
    if (configurationService.closeClientOnStop()) {
      getKubernetesClient().close();
    }

    started = false;
  }

  /**
   * Add a registration requests for the specified reconciler with this operator. The effective
   * registration of the reconciler is delayed till the operator is started.
   *
   * @param reconciler the reconciler to register
   * @param <P> the {@code CustomResource} type associated with the reconciler
   * @return registered controller
   * @throws OperatorException if a problem occurred during the registration process
   */
  public <P extends HasMetadata> RegisteredController<P> register(Reconciler<P> reconciler)
      throws OperatorException {
    final var controllerConfiguration = configurationService.getConfigurationFor(reconciler);
    return register(reconciler, controllerConfiguration);
  }

  /**
   * Add a registration requests for the specified reconciler with this operator, overriding its
   * default configuration by the specified one (usually created via {@link
   * io.javaoperatorsdk.operator.api.config.ControllerConfigurationOverrider#override(ControllerConfiguration)},
   * passing it the reconciler's original configuration. The effective registration of the
   * reconciler is delayed till the operator is started.
   *
   * @param reconciler part of the reconciler to register
   * @param configuration the configuration with which we want to register the reconciler
   * @param <P> the {@code HasMetadata} type associated with the reconciler
   * @return registered controller
   * @throws OperatorException if a problem occurred during the registration process
   */
  public <P extends HasMetadata> RegisteredController<P> register(
      Reconciler<P> reconciler, ControllerConfiguration<P> configuration) throws OperatorException {
    if (started) {
      throw new OperatorException("Operator already started. Register all the controllers before.");
    }

    if (configuration == null) {
      throw new OperatorException(
          "Cannot register reconciler with name "
              + reconciler.getClass().getCanonicalName()
              + " reconciler named "
              + ReconcilerUtilsInternal.getNameFor(reconciler)
              + " because its configuration cannot be found.\n"
              + " Known reconcilers are: "
              + configurationService.getKnownReconcilerNames());
    }

    final var controller = new Controller<>(reconciler, configuration, getKubernetesClient());

    controllerManager.add(controller);

    final var informerConfig = configuration.getInformerConfig();
    final var watchedNS =
        informerConfig.watchAllNamespaces()
            ? "[all namespaces]"
            : informerConfig.getEffectiveNamespaces(configuration);

    log.info(
        "Registered reconciler: '{}' for resource: '{}' for namespace(s): {}",
        configuration.getName(),
        configuration.getResourceClass(),
        watchedNS);
    return controller;
  }

  /**
   * Method to register operator and facilitate configuration override.
   *
   * @param reconciler part of the reconciler to register
   * @param configOverrider consumer to use to change config values
   * @param <P> the {@code HasMetadata} type associated with the reconciler
   * @return registered controller
   */
  public <P extends HasMetadata> RegisteredController<P> register(
      Reconciler<P> reconciler, Consumer<ControllerConfigurationOverrider<P>> configOverrider) {
    final var controllerConfiguration = configurationService.getConfigurationFor(reconciler);
    var configToOverride = ControllerConfigurationOverrider.override(controllerConfiguration);
    configOverrider.accept(configToOverride);
    return register(reconciler, configToOverride.build());
  }

  public Optional<RegisteredController> getRegisteredController(String name) {
    return controllerManager.get(name).map(RegisteredController.class::cast);
  }

  public Set<RegisteredController> getRegisteredControllers() {
    return new HashSet<>(controllerManager.controllers());
  }

  public int getRegisteredControllersNumber() {
    return controllerManager.size();
  }

  public RuntimeInfo getRuntimeInfo() {
    return new RuntimeInfo(this);
  }

  boolean isStarted() {
    return started;
  }

  public ConfigurationService getConfigurationService() {
    return configurationService;
  }

  /**
   * Make it possible for extensions to set the {@link ConfigurationService} after the operator has
   * been initialized
   *
   * @param configurationService the {@link ConfigurationService} to use for this operator
   */
  protected void setConfigurationService(ConfigurationService configurationService) {
    init(configurationService, false);
  }
}
