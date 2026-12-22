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
package io.javaoperatorsdk.operator.api.config;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.javaoperatorsdk.operator.performance.jmh.Stubs;

/**
 * Cloning with the default {@link Cloner}, which happens to the primary resource before every
 * reconciliation. A config map with the given number of entries stands in for a primary resource of
 * that size.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Benchmark)
public class ResourceClonerBenchmark {

  @Param({"10", "1000"})
  private int dataEntries;

  private Cloner cloner;
  private ConfigMap resource;

  @Setup
  public void setup() {
    var client =
        Stubs.of(
            KubernetesClient.class,
            Map.of("getKubernetesSerialization", new KubernetesSerialization()));
    cloner =
        ConfigurationService.newOverriddenConfigurationService(o -> o.withKubernetesClient(client))
            .getResourceCloner();

    var builder =
        new ConfigMapBuilder()
            .withNewMetadata()
            .withName("primary")
            .withNamespace("default")
            .withResourceVersion("123456")
            .addToLabels("app.kubernetes.io/name", "benchmark")
            .endMetadata();
    for (int i = 0; i < dataEntries; i++) {
      builder.addToData("key-" + i, "value-" + i + "-" + "x".repeat(32));
    }
    resource = builder.build();
    if (!cloneResource().equals(resource)) {
      throw new IllegalStateException("The clone is expected to equal the original");
    }
  }

  @Benchmark
  public ConfigMap cloneResource() {
    return cloner.clone(resource);
  }
}
