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
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.javaoperatorsdk.operator.TestUtils;
import io.javaoperatorsdk.operator.api.config.BaseConfigurationService;
import io.javaoperatorsdk.operator.api.config.ControllerConfiguration;
import io.javaoperatorsdk.operator.performance.results.PerformanceTest;
import io.javaoperatorsdk.operator.performance.results.PerformanceTestResults;
import io.javaoperatorsdk.operator.processing.event.rate.LinearRateLimiter;
import io.javaoperatorsdk.operator.processing.event.source.ResourceAction;
import io.javaoperatorsdk.operator.processing.event.source.controller.ControllerEventSource;
import io.javaoperatorsdk.operator.processing.event.source.controller.ResourceEvent;
import io.javaoperatorsdk.operator.processing.event.source.timer.TimerEventSource;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@PerformanceTest(type = PerformanceTest.IN_PROCESS)
@SuppressWarnings({"rawtypes", "unchecked"})
class EventProcessorThroughputTest {

  private static final Logger log = LoggerFactory.getLogger(EventProcessorThroughputTest.class);
  private static final int EVENT_COUNT = 1000;
  private static final Duration TIMEOUT = Duration.ofSeconds(30);

  private final Map<ResourceID, TestCustomResource> resources = new HashMap<>();
  private final CountDownLatch reconciled = new CountDownLatch(EVENT_COUNT);
  private final BaseConfigurationService configurationService = new BaseConfigurationService();
  private EventProcessor eventProcessor;

  @BeforeEach
  void setup() {
    for (int i = 0; i < EVENT_COUNT; i++) {
      var resource = TestUtils.testCustomResource();
      resources.put(ResourceID.fromResource(resource), resource);
    }

    var reconciliationDispatcher = mock(ReconciliationDispatcher.class);
    when(reconciliationDispatcher.handleExecution(any()))
        .thenAnswer(
            invocation -> {
              reconciled.countDown();
              return PostExecutionControl.defaultDispatch();
            });

    var controllerEventSource = mock(ControllerEventSource.class);
    when(controllerEventSource.get(any()))
        .thenAnswer(invocation -> Optional.ofNullable(resources.get(invocation.getArgument(0))));

    var eventSourceManager = mock(EventSourceManager.class);
    when(eventSourceManager.getControllerEventSource()).thenReturn(controllerEventSource);
    when(eventSourceManager.retryEventSource()).thenReturn(mock(TimerEventSource.class));

    var config = mock(ControllerConfiguration.class);
    when(config.getName()).thenReturn("throughput-test");
    when(config.getRetry()).thenReturn(null);
    when(config.getRateLimiter()).thenReturn(LinearRateLimiter.deactivatedRateLimiter());
    when(config.maxReconciliationInterval()).thenReturn(Optional.of(Duration.ofHours(1)));
    when(config.getConfigurationService()).thenReturn(configurationService);
    when(config.triggerReconcilerOnAllEvents()).thenReturn(false);

    eventProcessor = new EventProcessor(config, reconciliationDispatcher, eventSourceManager, null);
    eventProcessor.start();
  }

  @AfterEach
  void tearDown() {
    eventProcessor.stop();
    configurationService.getExecutorServiceManager().stop(Duration.ZERO);
  }

  @Test
  void shouldProcessEventsWithAcceptableThroughput(PerformanceTestResults results)
      throws InterruptedException {
    var events =
        resources.entrySet().stream()
            .map(e -> new ResourceEvent(ResourceAction.UPDATED, e.getKey(), e.getValue()))
            .toList();

    var start = System.nanoTime();
    events.forEach(eventProcessor::handleEvent);
    var submitted = System.nanoTime();
    var allReconciled = reconciled.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    var end = System.nanoTime();

    assertThat(allReconciled)
        .as("all %d events should be reconciled within %s", EVENT_COUNT, TIMEOUT)
        .isTrue();

    var eventsPerSecond = EVENT_COUNT * 1_000_000_000.0 / (end - start);
    log.info(
        "EventProcessor throughput: {} events reconciled in {} ms ({} events/sec)",
        EVENT_COUNT,
        (end - start) / 1_000_000,
        String.format("%.1f", eventsPerSecond));

    results
        .param("eventCount", EVENT_COUNT)
        .recordElapsed("submit", start, submitted)
        .recordElapsed("reconcile", start, end)
        .record("throughput", eventsPerSecond, "events/s");

    assertThat(eventsPerSecond)
        .as("Event processing throughput should exceed 100 events/sec")
        .isGreaterThan(100.0);
  }
}
