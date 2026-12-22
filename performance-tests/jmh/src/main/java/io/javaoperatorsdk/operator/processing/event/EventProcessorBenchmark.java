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
package io.javaoperatorsdk.operator.processing.event;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import io.javaoperatorsdk.operator.TestUtils;
import io.javaoperatorsdk.operator.api.config.ConfigurationService;
import io.javaoperatorsdk.operator.api.config.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.config.dependent.DependentResourceSpec;
import io.javaoperatorsdk.operator.api.config.informer.InformerConfiguration;
import io.javaoperatorsdk.operator.performance.jmh.Stubs;
import io.javaoperatorsdk.operator.processing.Controller;
import io.javaoperatorsdk.operator.processing.event.source.ResourceAction;
import io.javaoperatorsdk.operator.processing.event.source.controller.ControllerEventSource;
import io.javaoperatorsdk.operator.processing.event.source.controller.ResourceEvent;
import io.javaoperatorsdk.operator.processing.event.source.timer.TimerEventSource;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

/**
 * Handling an event of a primary resource up to the end of its reconciliation: marking the event,
 * submitting the reconciliation, dispatching it and processing its result. The reconciliation is
 * run on the calling thread and the reconciler does nothing, so what is measured is the bookkeeping
 * of the event processor, without the handoff to the executor threads.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Thread)
@SuppressWarnings({"rawtypes", "unchecked"})
public class EventProcessorBenchmark {

  private static final int RESOURCES = 1000;

  private ConfigurationService configurationService;
  private TimerEventSource<TestCustomResource> retryTimer;
  private NoOpReconciliationDispatcher reconciliationDispatcher;
  private EventProcessor eventProcessor;
  private ResourceEvent[] events;
  private int next;

  @Setup
  public void setup() {
    var resources = new HashMap<ResourceID, TestCustomResource>();
    events = new ResourceEvent[RESOURCES];
    for (int i = 0; i < RESOURCES; i++) {
      var resource = TestUtils.testCustomResource();
      var id = ResourceID.fromResource(resource);
      resources.put(id, resource);
      events[i] = new ResourceEvent(ResourceAction.UPDATED, id, resource);
    }

    reconciliationDispatcher = Stubs.withoutConstructor(NoOpReconciliationDispatcher.class);
    var cache = Stubs.withoutConstructor(MapBackedControllerEventSource.class);
    cache.resources = resources;
    // a real timer, rescheduling the maximal reconciliation interval is part of every
    // reconciliation
    retryTimer = new TimerEventSource<>();
    retryTimer.start();
    var eventSourceManager = Stubs.withoutConstructor(BenchmarkEventSourceManager.class);
    eventSourceManager.controllerEventSource = cache;
    eventSourceManager.retryTimer = retryTimer;

    configurationService =
        ConfigurationService.newOverriddenConfigurationService(
            o -> o.withExecutorService(new CallingThreadExecutorService()));

    eventProcessor =
        new EventProcessor(
            new BenchmarkControllerConfiguration(configurationService),
            reconciliationDispatcher,
            eventSourceManager,
            null);
    eventProcessor.start();

    handleSingleEvent();
    if (reconciliationDispatcher.reconciliations != 1) {
      throw new IllegalStateException("Every event is expected to be reconciled");
    }
  }

  @TearDown
  public void tearDown() {
    eventProcessor.stop();
    retryTimer.stop();
    configurationService.getExecutorServiceManager().stop(Duration.ZERO);
  }

  @Benchmark
  public void handleSingleEvent() {
    eventProcessor.handleEvent(events[next]);
    next = (next + 1) % RESOURCES;
  }

  // The following classes are created without running their constructors, which need a whole
  // controller, see Stubs.withoutConstructor. They only implement what the event processor uses.

  private static final class NoOpReconciliationDispatcher
      extends ReconciliationDispatcher<TestCustomResource> {

    private long reconciliations;

    private NoOpReconciliationDispatcher() {
      super(null);
    }

    @Override
    public PostExecutionControl<TestCustomResource> handleExecution(
        ExecutionScope<TestCustomResource> executionScope) {
      reconciliations++;
      return PostExecutionControl.defaultDispatch();
    }
  }

  private static final class MapBackedControllerEventSource
      extends ControllerEventSource<TestCustomResource> {

    private Map<ResourceID, TestCustomResource> resources;

    private MapBackedControllerEventSource() {
      super(null);
    }

    @Override
    public Optional<TestCustomResource> get(ResourceID resourceID) {
      return Optional.ofNullable(resources.get(resourceID));
    }
  }

  private static final class BenchmarkEventSourceManager
      extends EventSourceManager<TestCustomResource> {

    private ControllerEventSource<TestCustomResource> controllerEventSource;
    private TimerEventSource<TestCustomResource> retryTimer;

    private BenchmarkEventSourceManager() {
      super(null);
    }

    @Override
    public ControllerEventSource<TestCustomResource> getControllerEventSource() {
      return controllerEventSource;
    }

    @Override
    TimerEventSource<TestCustomResource> retryEventSource() {
      return retryTimer;
    }

    @Override
    public Controller<TestCustomResource> getController() {
      return null;
    }
  }

  /** Relies on the defaults of the interface, like a controller with no explicit configuration. */
  private static final class BenchmarkControllerConfiguration
      implements ControllerConfiguration<TestCustomResource> {

    private final ConfigurationService configurationService;

    private BenchmarkControllerConfiguration(ConfigurationService configurationService) {
      this.configurationService = configurationService;
    }

    @Override
    public String getName() {
      return "benchmark";
    }

    @Override
    public String getAssociatedReconcilerClassName() {
      return "io.javaoperatorsdk.operator.BenchmarkReconciler";
    }

    @Override
    public ConfigurationService getConfigurationService() {
      return configurationService;
    }

    @Override
    public <C> C getConfigurationFor(DependentResourceSpec<?, TestCustomResource, C> spec) {
      return null;
    }

    @Override
    public InformerConfiguration<TestCustomResource> getInformerConfig() {
      return null;
    }
  }

  private static final class CallingThreadExecutorService extends AbstractExecutorService {

    private volatile boolean shutdown;

    @Override
    public void execute(Runnable command) {
      command.run();
    }

    @Override
    public void shutdown() {
      shutdown = true;
    }

    @Override
    public List<Runnable> shutdownNow() {
      shutdown = true;
      return List.of();
    }

    @Override
    public boolean isShutdown() {
      return shutdown;
    }

    @Override
    public boolean isTerminated() {
      return shutdown;
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
      return shutdown;
    }
  }
}
