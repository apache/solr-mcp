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

// This file builds buildSrc itself (not the main project). See buildSrc/README.md.
plugins {
    // Lets us write Gradle build logic — tasks and the convention plugin — in Kotlin,
    // and turns the `*.gradle.kts` files under src/main/kotlin into apply-by-id plugins.
    `kotlin-dsl`
}

dependencies {
    // Versions come from the root gradle/libs.versions.toml, which buildSrc/settings.gradle.kts
    // imports as `libs`.

    // Makes the Apache RAT plugin (id `org.nosphere.apache.rat`) available to the
    // `org.apache.solr.mcp.rat` convention plugin's `plugins {}` block.
    implementation(libs.apache.rat.gradle.plugin)

    // Typed reader for the CycloneDX SBOM (see the catalog entry for why its version is pinned).
    implementation(libs.cyclonedx.core.java)

    // Only used by the task unit tests under src/test (the main code needs no extra deps;
    // the Gradle API is provided by the kotlin-dsl plugin).
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

// Since Gradle 8 the root build asks buildSrc only for the jar it puts on the build script
// classpath, so buildSrc's tests no longer run. Finalizing the jar with them brings them
// back: any root invocation, `./gradlew build` included, fails when the license, NOTICE or
// RAT tasks regress, and the tests are up to date unless buildSrc changed. It can't be
// `dependsOn`: compiling the Kotlin tests needs the jar, which would be a cycle.
tasks.jar {
    finalizedBy(tasks.test)
}
