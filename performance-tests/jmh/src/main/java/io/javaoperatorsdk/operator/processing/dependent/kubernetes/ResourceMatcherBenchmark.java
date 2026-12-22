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
package io.javaoperatorsdk.operator.processing.dependent.kubernetes;

import java.util.LinkedHashMap;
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
import io.fabric8.kubernetes.api.model.FieldsV1;
import io.fabric8.kubernetes.api.model.ManagedFieldsEntryBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import io.javaoperatorsdk.operator.api.config.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.performance.jmh.Stubs;

/**
 * Matching of an actual dependent resource with its desired state, which every reconciliation does
 * for every Kubernetes dependent resource. Measures the common case of a resource that is up to
 * date: with server-side apply (the default) and with the generic matcher used without it.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Benchmark)
@SuppressWarnings({"rawtypes", "unchecked"})
public class ResourceMatcherBenchmark {

  private static final String FIELD_MANAGER = "benchmark-controller";
  private static final String MANAGED_LABEL = "app.kubernetes.io/managed-by";

  @Param({"10", "100"})
  private int dataEntries;

  private ConfigMap desired;
  private ConfigMap actual;
  private Context context;
  private SSABasedGenericKubernetesResourceMatcher<ConfigMap> ssaMatcher;

  @Setup
  public void setup() {
    var client =
        Stubs.of(
            KubernetesClient.class,
            Map.of("getKubernetesSerialization", new KubernetesSerialization()));
    var configuration =
        Stubs.of(ControllerConfiguration.class, Map.of("fieldManager", FIELD_MANAGER));
    context =
        Stubs.of(
            Context.class,
            Map.of("getClient", client, "getControllerConfiguration", configuration));

    var data = new LinkedHashMap<String, String>();
    var managedData = new LinkedHashMap<String, Object>();
    for (int i = 0; i < dataEntries; i++) {
      data.put("key-" + i, "value-" + i + "-" + "x".repeat(32));
      managedData.put("f:key-" + i, Map.of());
    }
    desired =
        new ConfigMapBuilder()
            .withNewMetadata()
            .withName("dependent")
            .withNamespace("default")
            .addToLabels(MANAGED_LABEL, "josdk")
            .endMetadata()
            .withData(data)
            .build();

    var appliedFields = new FieldsV1();
    appliedFields.setAdditionalProperty("f:data", managedData);
    appliedFields.setAdditionalProperty(
        "f:metadata", Map.of("f:labels", Map.of("f:" + MANAGED_LABEL, Map.of())));
    var otherFields = new FieldsV1();
    otherFields.setAdditionalProperty("f:metadata", Map.of("f:labels", Map.of("f:team", Map.of())));
    // what the API server returns: server populated metadata, and fields of another manager too
    actual =
        new ConfigMapBuilder(desired)
            .editMetadata()
            .withUid("3b1a2c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
            .withResourceVersion("123456")
            .withCreationTimestamp("2026-12-01T10:00:00Z")
            .addToLabels("team", "platform")
            .withManagedFields(
                new ManagedFieldsEntryBuilder()
                    .withManager(FIELD_MANAGER)
                    .withOperation(SSABasedGenericKubernetesResourceMatcher.APPLY_OPERATION)
                    .withApiVersion("v1")
                    .withFieldsType("FieldsV1")
                    .withFieldsV1(appliedFields)
                    .withTime("2026-12-01T10:00:00Z")
                    .build(),
                new ManagedFieldsEntryBuilder()
                    .withManager("kubectl-label")
                    .withOperation("Update")
                    .withApiVersion("v1")
                    .withFieldsType("FieldsV1")
                    .withFieldsV1(otherFields)
                    .withTime("2026-12-01T11:00:00Z")
                    .build())
            .endMetadata()
            .build();

    ssaMatcher = SSABasedGenericKubernetesResourceMatcher.getInstance();
    if (!ssaMatch() || !genericMatch()) {
      throw new IllegalStateException("The benchmark resources are expected to match");
    }
  }

  @Benchmark
  public boolean ssaMatch() {
    return ssaMatcher.matches(actual, desired, context);
  }

  @Benchmark
  public boolean genericMatch() {
    return GenericKubernetesResourceMatcher.match(desired, actual, false, false, context).matched();
  }
}
