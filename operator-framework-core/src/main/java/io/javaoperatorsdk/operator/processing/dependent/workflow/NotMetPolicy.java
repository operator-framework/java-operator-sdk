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
package io.javaoperatorsdk.operator.processing.dependent.workflow;

/**
 * Determines what happens with a dependent resource, and the dependents depending on it, when its
 * reconcile precondition is not met.
 */
public enum NotMetPolicy {
  /**
   * The secondary resource is deleted, as are the secondary resources of the dependents depending
   * on it. This is the default behavior.
   */
  DELETE,
  /**
   * The secondary resource is left as it is: it is neither reconciled nor deleted. The dependents
   * depending on it are not reconciled either, and are not deleted because of this dependent,
   * although they are still deleted if another dependent they depend on is deleted because its
   * reconcile precondition or its activation condition is not met. Retained dependents are reported
   * as not ready.
   */
  RETAIN
}
