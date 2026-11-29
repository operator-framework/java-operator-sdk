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
package io.javaoperatorsdk.operator.health;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InformerResourceVersionHealthCheckTest {

  private final AtomicLong time = new AtomicLong();
  private final InformerResourceVersionHealthCheck check =
      new InformerResourceVersionHealthCheck(Duration.ofMinutes(10), time::get);

  @Test
  void reportsOnlyVersionsThatHaveNotAdvancedWithinTheTimeout() {
    var first = indicator("1");
    var second = indicator("2");
    var informers = Map.of("first", first, "second", second);

    assertThat(check.staleInformers(informers)).isEmpty();
    time.set(Duration.ofMinutes(9).toNanos());
    when(second.getLastSyncResourceVersion()).thenReturn("3");
    assertThat(check.staleInformers(informers)).isEmpty();

    time.set(Duration.ofMinutes(10).toNanos());
    assertThat(check.staleInformers(informers)).containsExactly("first");
    when(first.getLastSyncResourceVersion()).thenReturn("4");
    assertThat(check.staleInformers(informers)).isEmpty();

    time.set(Duration.ofMinutes(19).toNanos());
    assertThat(check.staleInformers(informers)).containsExactly("second");
  }

  @Test
  void ignoresUnavailableVersionsAndResetsAfterAnUnhealthyPeriod() {
    var informer = indicator(null);
    var informers = Map.of("informer", informer);

    assertThat(check.staleInformers(informers)).isEmpty();
    time.set(Duration.ofMinutes(20).toNanos());
    assertThat(check.staleInformers(informers)).isEmpty();

    when(informer.getLastSyncResourceVersion()).thenReturn("1");
    assertThat(check.staleInformers(informers)).isEmpty();
    time.set(Duration.ofMinutes(31).toNanos());
    assertThat(check.staleInformers(informers)).containsExactly("informer");

    when(informer.getStatus()).thenReturn(Status.UNHEALTHY);
    assertThat(check.staleInformers(informers)).isEmpty();
    when(informer.getStatus()).thenReturn(Status.HEALTHY);
    assertThat(check.staleInformers(informers)).isEmpty();
  }

  @Test
  void forgetsRemovedAndReplacedInformers() {
    var original = indicator("1");
    assertThat(check.staleInformers(Map.of("informer", original))).isEmpty();
    time.set(Duration.ofMinutes(11).toNanos());
    assertThat(check.staleInformers(Map.of("informer", original))).containsExactly("informer");

    assertThat(check.staleInformers(Map.of())).isEmpty();
    assertThat(check.staleInformers(Map.of("informer", original))).isEmpty();
    time.set(Duration.ofMinutes(22).toNanos());
    assertThat(check.staleInformers(Map.of("informer", indicator("1")))).isEmpty();
  }

  @Test
  void requiresAPositiveTimeout() {
    assertThatThrownBy(() -> new InformerResourceVersionHealthCheck(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static InformerHealthIndicator indicator(String resourceVersion) {
    var indicator = mock(InformerHealthIndicator.class);
    when(indicator.getStatus()).thenReturn(Status.HEALTHY);
    when(indicator.getLastSyncResourceVersion()).thenReturn(resourceVersion);
    return indicator;
  }
}
