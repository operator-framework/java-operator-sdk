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
import java.util.Optional;
import java.util.function.LongSupplier;

import io.javaoperatorsdk.operator.api.config.AnnotationConfigurable;

/** Limits reconciliation submissions per resource over a rolling time window. */
public class SlidingWindowRateLimiter
    implements RateLimiter<SlidingWindowRateState>, AnnotationConfigurable<RateLimited> {

  /** To turn off rate limiting set limit for period to a non-positive number */
  public static final int NO_LIMIT_PERIOD = -1;

  public static final int DEFAULT_REFRESH_PERIOD_SECONDS = 10;
  public static final Duration DEFAULT_REFRESH_PERIOD =
      Duration.ofSeconds(DEFAULT_REFRESH_PERIOD_SECONDS);

  private final LongSupplier nanoTime;
  private Duration refreshPeriod;
  private int limitForPeriod;

  public static SlidingWindowRateLimiter deactivatedRateLimiter() {
    return new SlidingWindowRateLimiter();
  }

  public SlidingWindowRateLimiter() {
    this(DEFAULT_REFRESH_PERIOD, NO_LIMIT_PERIOD);
  }

  public SlidingWindowRateLimiter(Duration refreshPeriod, int limitForPeriod) {
    this(refreshPeriod, limitForPeriod, System::nanoTime);
  }

  SlidingWindowRateLimiter(Duration refreshPeriod, int limitForPeriod, LongSupplier nanoTime) {
    this.nanoTime = nanoTime;
    this.refreshPeriod = refreshPeriod;
    this.limitForPeriod = limitForPeriod;
  }

  @Override
  public Optional<Duration> isLimited(RateLimitState rateLimitState) {
    if (!(rateLimitState instanceof SlidingWindowRateState actualState)) {
      throw new IllegalArgumentException(
          "Expected a SlidingWindowRateState created by SlidingWindowRateLimiter");
    }
    if (!isActivated()) {
      return Optional.empty();
    }
    var waitNanos =
        actualState.tryAcquire(nanoTime.getAsLong(), refreshPeriod.toNanos(), limitForPeriod);
    return waitNanos == 0 ? Optional.empty() : Optional.of(Duration.ofNanos(waitNanos));
  }

  @Override
  public SlidingWindowRateState initState() {
    return new SlidingWindowRateState();
  }

  @Override
  public void initFrom(RateLimited configuration) {
    this.refreshPeriod = Duration.of(configuration.within(), configuration.unit().toChronoUnit());
    this.limitForPeriod = configuration.maxReconciliations();
  }

  public boolean isActivated() {
    return limitForPeriod > 0;
  }

  public int getLimitForPeriod() {
    return limitForPeriod;
  }

  public Duration getRefreshPeriod() {
    return refreshPeriod;
  }
}
