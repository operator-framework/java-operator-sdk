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

import io.javaoperatorsdk.operator.processing.event.rate.RateLimiter.RateLimitState;

class SlidingWindowRateState implements RateLimitState {

  private long[] grants;
  private int firstGrantIndex;
  private int size;

  long tryAcquire(long now, long periodNanos, int limit) {
    while (size > 0 && now - grants[firstGrantIndex] >= periodNanos) {
      firstGrantIndex = grantIndex(1);
      size--;
    }
    if (size >= limit) {
      var elapsedNanos = now - grants[grantIndex(size - limit)];
      return periodNanos - elapsedNanos;
    }
    if (grants == null) {
      grants = new long[1];
    } else if (size == grants.length) {
      grow(limit);
    }
    grants[grantIndex(size)] = now;
    size++;
    return 0;
  }

  int getGrantCapacity() {
    return grants == null ? 0 : grants.length;
  }

  private int grantIndex(int offset) {
    var remaining = grants.length - firstGrantIndex;
    return offset < remaining ? firstGrantIndex + offset : offset - remaining;
  }

  private void grow(int limit) {
    var capacity = grants.length;
    var expanded = new long[capacity + Math.min(capacity, limit - capacity)];
    var remaining = capacity - firstGrantIndex;
    System.arraycopy(grants, firstGrantIndex, expanded, 0, remaining);
    System.arraycopy(grants, 0, expanded, remaining, firstGrantIndex);
    grants = expanded;
    firstGrantIndex = 0;
  }
}
