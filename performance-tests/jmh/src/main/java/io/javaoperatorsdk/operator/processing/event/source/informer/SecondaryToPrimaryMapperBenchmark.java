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
package io.javaoperatorsdk.operator.processing.event.source.informer;

import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapBuilder;
import io.javaoperatorsdk.operator.TestUtils;
import io.javaoperatorsdk.operator.processing.GroupVersionKind;
import io.javaoperatorsdk.operator.processing.event.ResourceID;
import io.javaoperatorsdk.operator.processing.event.source.SecondaryToPrimaryMapper;
import io.javaoperatorsdk.operator.sample.simple.TestCustomResource;

/**
 * Mapping a secondary resource to its primary resource, which an informer event source does for
 * every event of a secondary resource, with each of the mappers the SDK provides.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
@State(Scope.Benchmark)
public class SecondaryToPrimaryMapperBenchmark {

  private static final String NAME_LABEL = "benchmark.javaoperatorsdk.io/primary-name";
  private static final String TYPE_LABEL = "benchmark.javaoperatorsdk.io/primary-type";

  private ConfigMap secondary;
  private SecondaryToPrimaryMapper<ConfigMap> ownerReferenceMapper;
  private SecondaryToPrimaryMapper<ConfigMap> annotationMapper;
  private SecondaryToPrimaryMapper<ConfigMap> labelMapper;

  @Setup
  public void setup() {
    ownerReferenceMapper = Mappers.fromOwnerReferences(TestCustomResource.class);
    annotationMapper = Mappers.fromDefaultAnnotations(TestCustomResource.class);
    labelMapper = Mappers.fromLabel(NAME_LABEL, TYPE_LABEL, TestCustomResource.class);

    var primary = TestUtils.testCustomResource();
    var name = primary.getMetadata().getName();
    var namespace = primary.getMetadata().getNamespace();
    secondary =
        new ConfigMapBuilder()
            .withNewMetadata()
            .withName(name + "-config")
            .withNamespace(namespace)
            .addNewOwnerReference()
            .withApiVersion(primary.getApiVersion())
            .withKind(primary.getKind())
            .withName(name)
            .withUid("3b1a2c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
            .withController(true)
            .endOwnerReference()
            .addToAnnotations(Mappers.DEFAULT_ANNOTATION_FOR_NAME, name)
            .addToAnnotations(Mappers.DEFAULT_ANNOTATION_FOR_NAMESPACE, namespace)
            .addToAnnotations(
                Mappers.DEFAULT_ANNOTATION_FOR_PRIMARY_TYPE,
                GroupVersionKind.gvkFor(TestCustomResource.class).toGVKString())
            .addToAnnotations("kubectl.kubernetes.io/last-applied-configuration", "{}")
            .addToLabels(NAME_LABEL, name)
            .addToLabels("app.kubernetes.io/name", "benchmark")
            .addToLabels("app.kubernetes.io/managed-by", "josdk")
            .endMetadata()
            .addToData("key", "value")
            .build();

    var expected = Set.of(ResourceID.fromResource(primary));
    if (!expected.equals(ownerReferences())
        || !expected.equals(annotations())
        || !expected.equals(labels())) {
      throw new IllegalStateException("Every mapper is expected to find the primary resource");
    }
  }

  @Benchmark
  public Set<ResourceID> ownerReferences() {
    return ownerReferenceMapper.toPrimaryResourceIDs(secondary);
  }

  @Benchmark
  public Set<ResourceID> annotations() {
    return annotationMapper.toPrimaryResourceIDs(secondary);
  }

  @Benchmark
  public Set<ResourceID> labels() {
    return labelMapper.toPrimaryResourceIDs(secondary);
  }
}
