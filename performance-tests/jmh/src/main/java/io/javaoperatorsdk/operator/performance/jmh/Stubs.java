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
package io.javaoperatorsdk.operator.performance.jmh;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Map;

import org.mockito.Mockito;
import org.mockito.plugins.InstantiatorProvider2;

/**
 * Stand-ins for the collaborators of the code under benchmark. Mocks are not used for that: a call
 * to a Mockito mock costs microseconds, more than a lot of the code that is measured.
 */
public final class Stubs {

  private Stubs() {}

  /**
   * An implementation of an interface returning the given values from the methods of the same name.
   * Default methods not listed keep their implementation, other methods throw, so that a benchmark
   * notices when the code it measures calls something it did not expect.
   */
  public static <T> T of(Class<T> type, Map<String, ?> results) {
    InvocationHandler handler =
        (proxy, method, args) -> {
          var name = method.getName();
          if (results.containsKey(name)) {
            return results.get(name);
          }
          if (method.getDeclaringClass() == Object.class) {
            return switch (name) {
              case "equals" -> proxy == args[0];
              case "hashCode" -> System.identityHashCode(proxy);
              default -> type.getSimpleName() + " stub";
            };
          }
          if (method.isDefault()) {
            return InvocationHandler.invokeDefault(proxy, method, args);
          }
          throw new UnsupportedOperationException(
              type.getSimpleName() + "." + name + " is not expected to be called");
        };
    return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
  }

  /**
   * Creates an instance of a class without running any of its constructors, for subclasses that
   * override the methods a benchmark needs of a class whose constructors need a whole controller.
   */
  public static <T> T withoutConstructor(Class<T> type) {
    return Mockito.framework()
        .getPlugins()
        .getDefaultPlugin(InstantiatorProvider2.class)
        .getInstantiator(null)
        .newInstance(type);
  }
}
