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

/**
 * @deprecated Use {@link SlidingWindowRateLimiter} instead.
 */
@Deprecated
public class LinearRateLimiter
    implements RateLimiter<RateState>, AnnotationConfigurable<RateLimited> {

  /** To turn off rate limiting set limit for period to a non-positive number */
  public static final int NO_LIMIT_PERIOD = SlidingWindowRateLimiter.NO_LIMIT_PERIOD;

  public static final int DEFAULT_REFRESH_PERIOD_SECONDS =
      SlidingWindowRateLimiter.DEFAULT_REFRESH_PERIOD_SECONDS;
  public static final Duration DEFAULT_REFRESH_PERIOD =
      SlidingWindowRateLimiter.DEFAULT_REFRESH_PERIOD;

  private final SlidingWindowRateLimiter delegate;

  public static LinearRateLimiter deactivatedRateLimiter() {
    return new LinearRateLimiter();
  }

  public LinearRateLimiter() {
    this(DEFAULT_REFRESH_PERIOD, NO_LIMIT_PERIOD);
  }

  public LinearRateLimiter(Duration refreshPeriod, int limitForPeriod) {
    this(refreshPeriod, limitForPeriod, System::nanoTime);
  }

  LinearRateLimiter(Duration refreshPeriod, int limitForPeriod, LongSupplier nanoTime) {
    delegate = new SlidingWindowRateLimiter(refreshPeriod, limitForPeriod, nanoTime);
  }

  @Override
  public Optional<Duration> isLimited(RateLimitState rateLimitState) {
    if (!isActivated() || !(rateLimitState instanceof RateState)) {
      return Optional.empty();
    }
    return delegate.isLimited(rateLimitState);
  }

  @Override
  public RateState initState() {
    return new RateState();
  }

  @Override
  public void initFrom(RateLimited configuration) {
    delegate.initFrom(configuration);
  }

  public boolean isActivated() {
    return delegate.isActivated();
  }

  public int getLimitForPeriod() {
    return delegate.getLimitForPeriod();
  }

  public Duration getRefreshPeriod() {
    return delegate.getRefreshPeriod();
  }
}
