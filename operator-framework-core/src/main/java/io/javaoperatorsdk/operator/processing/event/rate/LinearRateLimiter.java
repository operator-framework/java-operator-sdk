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

import io.javaoperatorsdk.operator.api.config.AnnotationConfigurable;

/**
 * A rate limiter that limits the number of permissions per fixed time window.
 *
 * @deprecated Use {@link SlidingWindowRateLimiter} for rolling-window rate limits.
 */
@Deprecated
public class LinearRateLimiter
    implements RateLimiter<RateState>, AnnotationConfigurable<RateLimited> {

  /** To turn off rate limiting set limit for period to a non-positive number */
  public static final int NO_LIMIT_PERIOD = -1;

  public static final int DEFAULT_REFRESH_PERIOD_SECONDS = 10;
  public static final Duration DEFAULT_REFRESH_PERIOD =
      Duration.ofSeconds(DEFAULT_REFRESH_PERIOD_SECONDS);

  private Duration refreshPeriod;
  private int limitForPeriod;

  public static LinearRateLimiter deactivatedRateLimiter() {
    return new LinearRateLimiter();
  }

  public LinearRateLimiter() {
    this(DEFAULT_REFRESH_PERIOD, NO_LIMIT_PERIOD);
  }

  public LinearRateLimiter(Duration refreshPeriod, int limitForPeriod) {
    this.refreshPeriod = refreshPeriod;
    this.limitForPeriod = limitForPeriod;
  }

  @Override
  public Optional<Duration> isLimited(RateLimitState rateLimitState) {
    if (!isActivated() || !(rateLimitState instanceof RateState actualState)) {
      return Optional.empty();
    }
    var now = System.nanoTime();
    var periodNanos = refreshPeriod.toNanos();
    var elapsedNanos = now - actualState.getLastRefreshNanos();
    if (elapsedNanos > periodNanos) {
      actualState.reset(now);
    }
    if (actualState.getCount() < limitForPeriod) {
      actualState.increaseCount();
      return Optional.empty();
    }
    return Optional.of(Duration.ofNanos(Math.max(0, periodNanos - elapsedNanos)));
  }

  @Override
  public RateState initState() {
    return RateState.initialState();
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
