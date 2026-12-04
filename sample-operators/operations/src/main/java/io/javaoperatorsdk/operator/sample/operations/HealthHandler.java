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
package io.javaoperatorsdk.operator.sample.operations;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;

import io.javaoperatorsdk.operator.Operator;
import io.javaoperatorsdk.operator.health.InformerResourceVersionHealthCheck;

/**
 * Combined health endpoint that checks whether all event sources (informers, polling sources, etc.)
 * are healthy. Before the operator has fully started the informers will not have synced yet, so
 * this endpoint naturally covers the startup case as well.
 *
 * <p>It also runs {@link InformerResourceVersionHealthCheck} on every request to detect informers
 * whose resource version has stopped advancing; the result is reported in the response body so it
 * is visible to callers, but it does not fail the probe (see the health-probes documentation for
 * why a quiet cluster can make this check report a false positive).
 */
public class HealthHandler extends Handler.Abstract {

  private final Operator operator;
  private final InformerResourceVersionHealthCheck resourceVersionHealthCheck =
      new InformerResourceVersionHealthCheck(Duration.ofMinutes(15));

  public HealthHandler(Operator operator) {
    this.operator = operator;
  }

  @Override
  public boolean handle(Request request, Response response, Callback callback) {
    var runtimeInfo = operator.getRuntimeInfo();
    var started = runtimeInfo.isStarted();
    Set<String> staleInformers =
        started ? resourceVersionHealthCheck.staleInformers(runtimeInfo) : Set.of();
    if (started && runtimeInfo.allEventSourcesAreHealthy()) {
      var message = staleInformers.isEmpty() ? "healthy" : "healthy, stale: " + staleInformers;
      sendMessage(response, 200, message, callback);
    } else {
      sendMessage(response, 503, "not healthy", callback);
    }
    return true;
  }

  static void sendMessage(Response response, int code, String message, Callback callback) {
    response.setStatus(code);
    response.getHeaders().put("Content-Type", "text/plain; charset=utf-8");
    response.write(true, ByteBuffer.wrap(message.getBytes(StandardCharsets.UTF_8)), callback);
  }
}
