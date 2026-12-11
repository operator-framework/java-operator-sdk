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
package io.javaoperatorsdk.operator.processing.event.rate;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlidingWindowRateLimiterTest {

  private static final Duration PERIOD = Duration.ofSeconds(3);
  private long nowNanos;

  @Test
  void enforcesRollingLimitAcrossWindowBoundary() {
    assertRollingLimitAcrossWindowBoundary(new SlidingWindowRateLimiter(PERIOD, 2, () -> nowNanos));
  }

  @Test
  void defaultRateLimiterEnforcesRollingLimitAcrossWindowBoundary() {
    assertRollingLimitAcrossWindowBoundary(new LinearRateLimiter(PERIOD, 2, () -> nowNanos));
  }

  @Test
  void acceptsSparseTrafficWithMaximumPermitLimit() {
    var limiter = new SlidingWindowRateLimiter(PERIOD, Integer.MAX_VALUE, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(3000);
    assertThat(limiter.isLimited(state)).isEmpty();
  }

  @Test
  void firstGrantAllocatesOneTimestampPerResource() throws ReflectiveOperationException {
    var limiter = new SlidingWindowRateLimiter(PERIOD, 100_000, () -> nowNanos);
    var grants = SlidingWindowRateState.class.getDeclaredField("grants");
    grants.setAccessible(true);

    for (var resource = 0; resource < 1_000; resource++) {
      var state = limiter.initState();
      assertThat(limiter.isLimited(state)).isEmpty();
      assertThat((long[]) grants.get(state)).hasSize(1);
    }
  }

  @Test
  void existingLinearRateStateHonorsLowerLimitAfterFirstGrant() {
    var limiter = new LinearRateLimiter(PERIOD, 2, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    limiter.initFrom(SinglePermit.class.getAnnotation(RateLimited.class));

    assertThat(limiter.getLimitForPeriod()).isEqualTo(1);
    assertThat(limiter.isLimited(state)).contains(PERIOD);
    advanceMillis(3000);
    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).contains(PERIOD);
  }

  @Test
  void loweringLimitWaitsForEnoughGrantsToExpire() {
    var limiter = new LinearRateLimiter(PERIOD, 2, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(1000);
    assertThat(limiter.isLimited(state)).isEmpty();
    limiter.initFrom(SinglePermit.class.getAnnotation(RateLimited.class));

    assertThat(limiter.isLimited(state)).contains(PERIOD);
    advanceMillis(2000);
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(1000));
    advanceMillis(1000);
    assertThat(limiter.isLimited(state)).isEmpty();
  }

  @Test
  void raisingLimitPreservesGrantsWhenHistoryWraps() {
    var limiter = new LinearRateLimiter(PERIOD, 2, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(1000);
    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(2000);
    assertThat(limiter.isLimited(state)).isEmpty();
    limiter.initFrom(ThreePermits.class.getAnnotation(RateLimited.class));

    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(1000));
  }

  @Test
  void permitsBurstsIndependentlyForEachResource() {
    var limiter = new SlidingWindowRateLimiter(PERIOD, 2, () -> nowNanos);
    var first = limiter.initState();
    var second = limiter.initState();

    assertThat(limiter.isLimited(first)).isEmpty();
    assertThat(limiter.isLimited(first)).isEmpty();
    assertThat(limiter.isLimited(first)).contains(PERIOD);
    assertThat(limiter.isLimited(second)).isEmpty();

    advanceMillis(3000);
    assertThat(limiter.isLimited(first)).isEmpty();
    assertThat(limiter.isLimited(first)).isEmpty();
    assertThat(limiter.isLimited(first)).contains(PERIOD);
  }

  @Test
  void returnsRemainingTimeForSinglePermit() {
    var limiter = new SlidingWindowRateLimiter(PERIOD, 1, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).contains(PERIOD);
    advanceMillis(1500);
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(1500));
    advanceMillis(1500);
    assertThat(limiter.isLimited(state)).isEmpty();
  }

  @Test
  void expiredGrantDoesNotReduceCapacityWhenTheBufferWasNotFull() {
    var limiter = new SlidingWindowRateLimiter(PERIOD, 2, () -> nowNanos);
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(3001);
    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).contains(PERIOD);
  }

  @Test
  void rateLimitCanBeTurnedOff() {
    var limiter = SlidingWindowRateLimiter.deactivatedRateLimiter();
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).isEmpty();
  }

  private void assertRollingLimitAcrossWindowBoundary(RateLimiter<?> limiter) {
    var state = limiter.initState();

    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(2900);
    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(150);
    assertThat(limiter.isLimited(state)).isEmpty();
    advanceMillis(10);
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(2840));

    advanceMillis(2839);
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(1));
    advanceMillis(1);
    assertThat(limiter.isLimited(state)).isEmpty();
    assertThat(limiter.isLimited(state)).contains(Duration.ofMillis(150));
  }

  private void advanceMillis(long millis) {
    nowNanos += Duration.ofMillis(millis).toNanos();
  }

  @RateLimited(maxReconciliations = 1, within = 3)
  private static class SinglePermit {}

  @RateLimited(maxReconciliations = 3, within = 3)
  private static class ThreePermits {}
}
