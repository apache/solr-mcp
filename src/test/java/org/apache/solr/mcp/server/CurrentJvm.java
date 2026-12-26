/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.mcp.server;

import java.nio.file.Path;

/**
 * The {@code java} launcher for tests that start the packaged jar as a subprocess.
 *
 * <p>A bare {@code java} resolves through {@code PATH}, which can be an older JDK than the Gradle
 * toolchain that compiled the jar; the subprocess then dies with {@code
 * UnsupportedClassVersionError} and the test only sees an MCP {@code initialize()} timeout. The
 * test JVM's own {@code java.home} is the toolchain JDK, so the subprocess runs on the same Java.
 */
public final class CurrentJvm {

  private static final String PATH_JAVA = "java";

  private CurrentJvm() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns the {@code java} executable of the JVM running the tests.
   *
   * <p>A native-image test binary ({@code ./gradlew nativeTest -Pnative}) has no {@code java.home}
   * unless it is started with {@code -Djava.home}, so it falls back to {@code java} on {@code
   * PATH}.
   *
   * @return the absolute path of the current JVM's {@code java}, or {@code java} when not running
   *     on a JVM
   */
  public static String javaExecutable() {
    String javaHome = System.getProperty("java.home");
    if (javaHome == null) {
      return PATH_JAVA;
    }
    return Path.of(javaHome, "bin", PATH_JAVA).toString();
  }
}
