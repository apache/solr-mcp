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

import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    `maven-publish`
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    jacoco
    alias(libs.plugins.errorprone)
    alias(libs.plugins.spotless)
    alias(libs.plugins.jib)
    alias(libs.plugins.graalvm.native) apply false
    alias(libs.plugins.cyclonedx)
    alias(libs.plugins.changelog)
    // Generates ASF source/binary LICENSE + NOTICE (buildSrc convention plugin).
    // Listed after spring-boot + cyclonedx so productionRuntimeClasspath and
    // cyclonedxBom exist when it wires its tasks. See buildSrc/.
    id("org.apache.solr.mcp.license-notice")
    // Enforces Apache license headers via Apache RAT (buildSrc convention plugin).
    // Wires `rat` into `check`, so `./gradlew build` audits headers. See buildSrc/.
    id("org.apache.solr.mcp.rat")
}

// GraalVM Native Image (Opt-In)
// =============================
// `-Pnative` is the single switch that controls all native-related behavior:
//   - applies the graalvm-native plugin (registers nativeCompile / nativeTest)
//   - Spring Boot's bootBuildImage auto-configures for native (Paketo native-image
//     buildpack) when graalvm-native is on the classpath
//   - dockerIntegrationTest tags the image accordingly
// Without `-Pnative`, the graalvm-native plugin is not applied and bootBuildImage
// produces a plain JVM Paketo image.
val nativeBuild = project.hasProperty("native")

// Native image profile selector: -Pprofile=stdio (default) or -Pprofile=http.
// Determines the Spring profile active during AOT, which decides whether the
// resulting native binary serves stdio or http transport.
val nativeProfile: String = (project.findProperty("profile") as String?) ?: "stdio"

if (nativeBuild) {
    apply(plugin = "org.graalvm.buildtools.native")
    require(nativeProfile == "stdio" || nativeProfile == "http") {
        "Invalid -Pprofile=$nativeProfile; expected 'stdio' or 'http'"
    }
}

// Shared GraalVM native-image arguments used by both graalvmNative (local builds)
// and bootBuildImage (Docker builds via Paketo buildpacks).
val nativeImageBuildArgs =
    listOf(
        "--no-fallback",
        "-H:+ReportExceptionStackTraces",
        "--initialize-at-build-time=io.opentelemetry.api",
        "--initialize-at-build-time=io.opentelemetry.context",
        "--initialize-at-build-time=io.opentelemetry.instrumentation.api",
        "--initialize-at-build-time=io.opentelemetry.instrumentation.logback",
    )

group = "org.apache.solr"
version = "1.0.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
    withSourcesJar()
    withJavadocJar()
}

// The JAR runs on Java 21, the minimum of Solr 10. The build and the images stay on JDK 25.
tasks.compileJava {
    options.release = 21
}

// ASF release policy requires every distributed artifact to carry the project's
// LICENSE and NOTICE files. This is handled by the `org.apache.solr.mcp.license-notice`
// convention plugin (buildSrc/): the source-form jars (thin jar, -sources, -javadoc)
// get the base Apache-2.0 LICENSE/NOTICE, while the binary fat bootJar gets generated
// files with an SBOM-derived third-party appendix. The plugin must own this wiring for
// the bootJar — bundling the base files here too would duplicate META-INF/LICENSE.
// See https://www.apache.org/legal/release-policy.html#licensing-documentation

// CycloneDX SBOM
// ==============
// What we no longer configure: *output*. Spring Boot 4's `CyclonedxPluginAction`
// auto-configures the `cyclonedxBom` task (type `org.cyclonedx.gradle.CyclonedxAggregateTask`)
// for cyclonedx 3.x -- it sets the output to `build/reports/cyclonedx/application.cdx.json`
// and makes the bootJar embed it at `META-INF/sbom/application.cdx.json`. The
// `org.apache.solr.mcp.license-notice` plugin reads the SBOM from that same path.
//
// What still needs configuring: *scope*. cyclonedx 3.x splits the work in two --
// `cyclonedxDirectBom` (`CyclonedxDirectTask`) resolves the dependency graph and owns
// `includeConfigs`; `cyclonedxBom` (`CyclonedxAggregateTask`) only aggregates its output.
// Left at defaults, the direct task scans every configuration, which puts JUnit, AssertJ,
// ByteBuddy, docker-java, JaCoCo, Error Prone and NullAway into the SBOM -- ~100 components
// that are not in the fat jar. That is invisible to our checks (the LICENSE appendix filters
// to shipped coordinates, and the completeness gate only fails on *missing* entries), but the
// SBOM ships at `META-INF/sbom/application.cdx.json` and is served from
// `/actuator/sbom/application`, where scanners read it as a claim about the artifact's
// contents -- test-only entries there become false-positive CVEs against a release.
// So scope the direct task to the shipped classpath, matching `generateBinaryLicense`.
//
// Historical note: this used to pin cyclonedx to 2.4.1 and set `outputName` by hand as well,
// because 3.x failed at configuration time on Gradle 9.4.1 (a variant-mutation conflict on
// `:cyclonedxDirectBom`). That is fixed as of 3.4.1, so the pin and the output-name wiring
// are gone -- see https://github.com/apache/solr-mcp/issues/186.
tasks.named<org.cyclonedx.gradle.CyclonedxDirectTask>("cyclonedxDirectBom") {
    includeConfigs.set(listOf("productionRuntimeClasspath"))
}

// Maven Publishing Configuration
// ==============================
// This configuration enables publishing the project artifacts to Maven repositories.
// The publishing block defines what artifacts are published and where they go.
//
// Artifacts Published:
// -------------------
// - Main JAR: The compiled application JAR
// - Sources JAR: Source code for IDE navigation and debugging
// - Javadoc JAR: Generated API documentation
//
// Publishing to Maven Local:
// -------------------------
// To install artifacts to your local Maven repository (~/.m2/repository):
//   ./gradlew publishToMavenLocal
//
// This is useful for:
// - Testing the library locally before publishing to a remote repository
// - Sharing artifacts between local projects during development
// - Verifying the published POM and artifact structure
//
// After publishing, artifacts will be available at:
//   ~/.m2/repository/org/apache/solr/solr-mcp/{version}/
//
// The publication includes:
// - solr-mcp-{version}.jar (main artifact)
// - solr-mcp-{version}-sources.jar (source code)
// - solr-mcp-{version}-javadoc.jar (API documentation)
// - solr-mcp-{version}.pom (Maven POM with dependencies)
publishing {
    publications {
        create<MavenPublication>("maven") {
            // Include the main JAR and all artifacts from the java component
            // This automatically includes sources and javadoc JARs when
            // withSourcesJar() and withJavadocJar() are configured above
            from(components["java"])
        }
    }
}

dependencies {

    developmentOnly(libs.bundles.spring.boot.dev)

    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.json)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.ai.starter.mcp.server.webmvc)
    implementation(libs.solr.solrj)
    // CommonMark for markdown parsing
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.yaml.front.matter)

    // Security
    implementation(libs.mcp.server.security)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.oauth2.resource.server)

    // Observability: Spring Boot 4 idiomatic OpenTelemetry support
    // spring-boot-starter-opentelemetry provides traces, metrics, and log export via OTLP
    // spring-boot-starter-aspectj enables @Observed annotation support (replaces starter-aop in SB4)
    implementation(libs.spring.boot.starter.opentelemetry)
    implementation(libs.spring.boot.starter.aspectj)
    implementation(libs.opentelemetry.logback.appender)
    runtimeOnly(libs.micrometer.registry.otlp)

    // Error Prone and NullAway for null safety analysis
    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)

    testImplementation(libs.bundles.test)
    testImplementation(libs.typesafe.spring.ai)
    testRuntimeOnly(libs.junit.platform.launcher)
}

dependencyManagement {
    imports {
        mavenBom("org.springframework.ai:spring-ai-bom:${libs.versions.spring.ai.get()}")
        // Spring Modulith is only on the test classpath (spring-modulith-starter-test in
        // the `test` bundle, used by ModularityTests). Spring Boot does not manage it, so
        // the BOM supplies the versions. Nothing from it reaches productionRuntimeClasspath,
        // so the bootJar, SBOM, binary LICENSE/NOTICE and native image are unchanged.
        mavenBom("org.springframework.modulith:spring-modulith-bom:${libs.versions.spring.modulith.get()}")
    }
}

// Configures Spring Boot plugin to generate build metadata at build time
// This creates META-INF/build-info.properties containing:
//   - build.artifact: The artifact name (e.g., "solr-mcp")
//   - build.group: The group ID (e.g., "org.apache.solr")
//   - build.name: The project name
//   - build.version: The version (e.g., "1.0.0-SNAPSHOT")
//
// build.time is excluded: it defaults to the current instant and is a task input, so it
// changed build-info.properties on every build, which put processResources, test and
// bootJar out of date and made the build cache miss every time. Spring Boot documents this
// side effect and this exclusion:
// https://docs.spring.io/spring-boot/4.2/gradle-plugin/integrating-with-actuator.html#integrating-with-actuator.build-info
// See also
// https://docs.gradle.org/current/userguide/best_practices_security.html#builds_should_be_reproducible
//
// When it executes:
//   - bootBuildInfo task runs before processResources during any build
//   - Triggered by: ./gradlew build, bootJar, test, classes, etc.
//   - The generated file is included in the JAR's classpath
//   - Tests can access it via: getResourceAsStream("/META-INF/build-info.properties")
//
// Use cases:
//   - Runtime version introspection via Spring Boot Actuator
//   - Dynamic JAR path resolution in tests (e.g., ClientStdio.java)
//   - Application metadata exposure through /actuator/info endpoint
springBoot {
    buildInfo {
        excludes.set(setOf("time"))
    }
}

// Testcontainers image pins live in gradle/libs.versions.toml; -Dsolr.test.image
// and -Dlgtm.test.image override them for a single run (e.g. the Solr
// compatibility matrix in CI).
val solrPin =
    libs.versions.test.image.solr
        .get()
val lgtmPin =
    libs.versions.test.image.lgtm
        .get()
val solrTestImage = System.getProperty("solr.test.image", solrPin)
val lgtmTestImage = System.getProperty("lgtm.test.image", lgtmPin)

tasks.withType<Test>().configureEach {
    useJUnitPlatform {
        // Only exclude docker integration tests from regular test runs, not from dockerIntegrationTest
        if (name != "dockerIntegrationTest") {
            excludeTags("docker-integration")
        }
        // LLM evals call a hosted model, so only ./gradlew eval runs them
        if (name != "eval") {
            excludeTags("llm-eval")
        }
    }
    // McpClientStdioIntegrationTest spawns `java -jar build/libs/<bootJar>` as a
    // subprocess. Without the jar as an input, `:test` runs before `:bootJar`
    // (e.g., when invoked transitively by `nativeTest`), the jar is missing, the
    // subprocess silently fails, and the MCP client times out on initialize().
    // Declaring it as an input (rather than dependsOn) also re-runs the tests when it changes.
    if (name != "dockerIntegrationTest") {
        inputs
            .files(tasks.bootJar)
            .withPropertyName("bootJar")
            .withPathSensitivity(PathSensitivity.NONE)
    }
    // Forward the Testcontainers image pins (or a per-run -D override) to test JVMs.
    systemProperty("solr.test.image", solrTestImage)
    systemProperty("lgtm.test.image", lgtmTestImage)
    if (name != "dockerIntegrationTest" && name != "eval") {
        finalizedBy(tasks.jacocoTestReport)
    }
}

// Three test tasks filter the same test classes by JUnit tag:
//
//   test             unit + integration   ./gradlew build (build -> check -> test)
//   unitTest         unit only            CI "unit-tests" job (ci.yml)
//   integrationTest  integration only     CI "integration-tests" and "solr-compatibility" jobs
//
// Only `test` is wired into the lifecycle, so `./gradlew build` runs every test once.
// unitTest and integrationTest run only when named, which CI does in separate jobs.
val unitTest =
    tasks.register<Test>("unitTest") {
        description = "Runs unit tests only (no Testcontainers)"
        group = "verification"

        useJUnitPlatform {
            excludeTags("integration", "docker-integration")
        }

        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath

        finalizedBy(tasks.jacocoTestReport)

        reports {
            html.outputLocation.set(layout.buildDirectory.dir("reports/unitTest"))
            junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/unitTest"))
        }
    }

val integrationTest =
    tasks.register<Test>("integrationTest") {
        description = "Runs Testcontainers-based integration tests"
        group = "verification"

        useJUnitPlatform {
            includeTags("integration")
        }

        testClassesDirs = sourceSets["test"].output.classesDirs
        classpath = sourceSets["test"].runtimeClasspath

        mustRunAfter(unitTest)
        finalizedBy(tasks.jacocoTestReport)

        reports {
            html.outputLocation.set(layout.buildDirectory.dir("reports/integrationTest"))
            junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/integrationTest"))
        }
    }

tasks.jacocoTestReport {
    // Report on whichever of the three finalizing test tasks ran. executionData(task) only
    // orders the report after it (mustRunAfter) and skips a missing .exec file; the
    // dependsOn(test) this replaces made the unitTest and integrationTest finalizers pull in
    // the full `test` task, so `./gradlew unitTest` ran every test. Under `./gradlew build`
    // the report reads test.exec, which covers both unit and integration tests.
    executionData(tasks.test.get(), unitTest.get(), integrationTest.get())
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
    }
    // Exclude docker integration tests from coverage
    classDirectories.setFrom(
        sourceSets.main.map {
            it.output.classesDirs.asFileTree.matching {
                exclude(
                    "**/DockerImageStdioIntegrationTest*.class",
                    "**/DockerImageHttpIntegrationTest*.class",
                )
            }
        },
    )
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        disableAllChecks.set(true) // Other error prone checks are disabled
        option("NullAway:OnlyNullMarked", "true") // Enable nullness checks only in null-marked code
        option("NullAway:HandleTestAssertionLibraries", "true") // Teach NullAway that JUnit assertNotNull narrows nullness
        error("NullAway") // bump checks from warnings (default) to errors
    }
}

// NullAway is currently disabled on test compilation. The rollout of @NullMarked
// to all sub-packages reveals many test sites that unbox / dereference a value
// declared as @Nullable in production code (e.g. metrics fields that are null
// when a Solr endpoint is unavailable). Each of those sites can be tightened by
// extracting a local + assertNotNull, but the volume (~30 sites) makes that a
// follow-up. Production code is fully enforced.
tasks.compileTestJava {
    options.errorprone.disable("NullAway")
}

// Disable Error Prone / NullAway for AOT-generated sources. The GraalVM native
// plugin registers compileAotJava and compileAotTestJava tasks that compile
// Spring Boot AOT-generated bean definitions. These generated sources contain
// patterns (e.g., args.get(0)) that NullAway flags as nullable, but they are
// correct code produced by the Spring AOT engine and cannot be modified.
// Filtering by name (not tasks.matching) avoids realizing every task to test the condition.
tasks
    .withType<JavaCompile>()
    .named { it == "compileAotJava" || it == "compileAotTestJava" }
    .configureEach {
        options.errorprone {
            disableAllChecks.set(true)
            disable("NullAway")
        }
    }

tasks.build {
    dependsOn(tasks.spotlessApply)
}

// Gradle Wrapper
// ==============
// gradle-wrapper.properties is generated, so its settings live here rather than as hand
// edits that the next `./gradlew wrapper` would silently reset. Upgrade with
// `./gradlew wrapper --gradle-version latest`, run twice so the new version regenerates
// the wrapper jar itself. `retries` covers downloading the Gradle distribution, which
// happens before the build exists: the generator's default of 0 turns a transient
// services.gradle.org failure into a red build.
tasks.wrapper {
    distributionType = Wrapper.DistributionType.BIN
    retries = 3
}

spotless {
    java {
        target("src/**/*.java")
        // Pinned so a Spotless upgrade cannot reformat the codebase on its own.
        googleJavaFormat("1.35.0")
        formatAnnotations()
    }
    kotlinGradle {
        target("*.gradle.kts")
        // Spotless 7.0.2's default; 1.8.0 rewrites every multi-line `when` branch.
        ktlint("1.5.0")
    }
}

// Release Notes / CHANGELOG.md (org.jetbrains.changelog)
// ========================================================
// Maintains CHANGELOG.md in Keep a Changelog format. Entries are added by hand to the
// [Unreleased] section as PRs land (see CONTRIBUTING guidance); at release time
// `patchChangelog` promotes [Unreleased] into a versioned section, and `getChangelog`
// extracts one version's notes for reuse (e.g. as a GitHub Release body).
//
//   ./gradlew patchChangelog                                   # cut [Unreleased] -> version section
//   ./gradlew getChangelog --console=plain -q --no-header --unreleased            # unreleased notes
//   ./gradlew getChangelog --console=plain -q --no-header --project-version=1.0.0 # one version's notes
//
// getChangelog requires either --unreleased or --project-version=<x>: it does not fall back to
// Gradle's own `project.version` (e.g. "1.0.0-SNAPSHOT") and fails with MissingVersionException
// if neither is given.
//
// patchChangelog names the new section after `project.version`, so run it after the release
// commit sets `version` above; `-Pversion=` does not work because this script assigns `version`.
// versionPrefix matches the release tags (releases/solr-mcp/<x>) so the generated compare and
// commits links resolve. See dev-docs/CHANGELOG_GUIDE.md and dev-docs/release-process.md.
changelog {
    repositoryUrl = "https://github.com/apache/solr-mcp"
    versionPrefix = "releases/solr-mcp/"
    groups = listOf("Added", "Changed", "Fixed", "Security")
}

// LLM Tool-Selection Evals
// ========================
// Opt-in: checks whether a model, given only the server's tool descriptions, picks the
// right tool and arguments (https://github.com/apache/solr-mcp/issues/256). Needs Docker
// and OPENAI_API_KEY; ./gradlew build never runs it. The agent uses Spring AI's OpenAI
// defaults, so no model settings are configured here.
//
//   ./gradlew eval
//
// The evals are test classes, but only this task runs them with the OpenAI model and MCP
// client starters on the classpath. Those starters auto-configure in every Spring context
// that can see them, and the OpenAI client fails to start without an API key, so on the
// test runtime classpath they would fail every @SpringBootTest in build and nativeTest.
// The `eval` source set has no sources of its own: it resolves the test dependencies plus
// the starters into the classpath below.
val eval: SourceSet by sourceSets.creating
configurations[eval.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[eval.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
dependencies {
    eval.implementationConfigurationName(libs.bundles.eval)
}

tasks.register<Test>("eval") {
    description = "Runs the LLM tool-selection evals (needs OPENAI_API_KEY)"
    group = "verification"

    useJUnitPlatform {
        includeTags("llm-eval")
    }

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].output + sourceSets["main"].output + eval.runtimeClasspath

    // Model output varies between runs, so never reuse a previous result
    outputs.upToDateWhen { false }

    // The jar the MCP client starts (application-integration-test.properties)
    val bootJarFile = tasks.bootJar.flatMap { it.archiveFile }
    doFirst { systemProperty("solr.mcp.jar", bootJarFile.get().asFile.absolutePath) }

    reports {
        html.outputLocation.set(layout.buildDirectory.dir("reports/eval"))
        junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/eval"))
    }
}

// Docker Integration Test Task
// =============================
// Runs integration tests against the appropriate Docker image:
//
//   ./gradlew dockerIntegrationTest                            # Jib JVM image — both stdio + http
//   ./gradlew dockerIntegrationTest -Pnative                   # Paketo native-stdio image
//   ./gradlew dockerIntegrationTest -Pnative -Pprofile=http    # Paketo native-http image
//
// Test selection per image mode (Image × Mode matrix in CLAUDE.md):
//   Jib JVM: stdio smoke + http endpoint + MCP stdio (Jib has clean stdout)
//   Native stdio: stdio smoke + MCP stdio (no http servlet beans)
//   Native http: http endpoint test (AOT'd for servlet)
tasks.register<Test>("dockerIntegrationTest") {
    description = "Runs integration tests for the Docker image"
    group = "verification"

    // Always run this task, don't use Gradle's up-to-date checking
    outputs.upToDateWhen { false }

    // No Docker probe while Gradle configures the build. Gradle advises against running external
    // processes at configuration time, and under the configuration cache a missing docker binary
    // fails every command (#336). Without Docker, jibDockerBuild / bootBuildImage stop with their
    // own error when this task runs; Testcontainers handles Docker in the tests themselves.
    dependsOn(if (nativeBuild) tasks.bootBuildImage else tasks.jibDockerBuild)

    useJUnitPlatform {
        includeTags("docker-integration")
    }

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath

    mustRunAfter(tasks.test)
    systemProperty("junit.jupiter.execution.timeout.default", "5m")

    if (nativeBuild) {
        exclude("**/SolrWarIntegrationTest*")
    } else {
        val warFile = tasks.named<War>("solrWar").flatMap { it.archiveFile }
        val jarDir = tasks.named<Sync>("solrJettyJars").map { it.destinationDir }
        inputs.file(warFile)
        inputs.dir(jarDir)
        doFirst {
            systemProperty("solr.mcp.war", warFile.get().asFile.absolutePath)
            systemProperty("solr.mcp.jetty.jars", jarDir.get().absolutePath)
        }
    }

    if (nativeBuild) {
        // Native images are tagged solr-mcp:<v>-native-<profile>; tests append
        // this suffix to BuildInfoReader.getDockerImageName().
        systemProperty("solr.mcp.docker.image.tag.suffix", "-native-$nativeProfile")
        if (nativeProfile == "stdio") {
            // stdio binary has no servlet beans → HTTP test would fail.
            exclude("**/DockerImageHttpIntegrationTest*")
        } else {
            // http binary has no stdio MCP transport → stdio MCP test would fail.
            // Smoke-only stdio test (DockerImageStdioIntegrationTest) is also
            // skipped because it spawns the container expecting stdin to stay open.
            exclude("**/DockerImageMcpClientStdioIntegrationTest*")
            exclude("**/DockerImageStdioIntegrationTest*")
        }
    }
    // For Jib JVM (no -Pnative): no exclusions — all three test classes run.

    testLogging {
        events("passed", "skipped", "failed", "standardOut", "standardError")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }

    reports {
        html.outputLocation.set(layout.buildDirectory.dir("reports/dockerIntegrationTest"))
        junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/dockerIntegrationTest"))
    }
}

// Docker images: Jib (JVM) + Paketo bootBuildImage (native, per-profile)
// ======================================================================
// Three image artifacts cover the full stdio/http × jvm/native matrix:
//
//   ./gradlew jibDockerBuild                              # JVM:    solr-mcp:<v>           (both stdio + http via PROFILES)
//   ./gradlew bootBuildImage -Pnative                     # Native: solr-mcp:<v>-native-stdio   (stdio only, AOT pinned)
//   ./gradlew bootBuildImage -Pnative -Pprofile=http      # Native: solr-mcp:<v>-native-http    (http only, AOT pinned)
//
// Why three images:
// - Jib's JVM image has clean stdout (java -jar entrypoint, no launcher script),
//   so a single image serves both stdio and http via runtime PROFILES.
// - Paketo's JVM image is unsuitable for stdio (libjvm helpers pollute stdout —
//   see https://github.com/paketo-buildpacks/libjvm/issues/482).
// - Native images must AOT-pin to one profile because Spring AOT bakes
//   spring.main.web-application-type into the binary; activating both profiles
//   picks `servlet` (http overrides stdio) and forces Tomcat to start regardless
//   of runtime PROFILES, breaking stdio. Hence one native image per profile.
//
// Multi-arch (amd64 + arm64) is handled in CI via a GitHub Actions matrix.

// Jib JVM image — clean stdout, multi-arch, both stdio and http modes.
jib {
    dockerClient {
        executable = System.getenv("DOCKER_EXECUTABLE")
            ?: System.getProperty("os.name").lowercase().let { os ->
                when {
                    "mac" in os -> "/usr/local/bin/docker"
                    "linux" in os -> "/usr/bin/docker"
                    "windows" in os -> "C:\\Program Files\\Docker\\Docker\\resources\\bin\\docker.exe"
                    else -> "docker"
                }
            }
    }
    from {
        image = "eclipse-temurin:25-jre"
        platforms {
            platform {
                architecture = "amd64"
                os = "linux"
            }
            platform {
                architecture = "arm64"
                os = "linux"
            }
        }
    }
    to {
        image = "solr-mcp:$version"

        tags = setOf("latest")
    }
    container {
        environment =
            mapOf(
                "PROFILES" to "stdio",
                "SPRING_DOCKER_COMPOSE_ENABLED" to "false",
            )
        jvmFlags = listOf("-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0")
        mainClass = "org.apache.solr.mcp.server.Main"
        ports = listOf("8080")
        labels.set(
            mapOf(
                "org.opencontainers.image.title" to "Solr MCP Server",
                "org.opencontainers.image.description" to "Spring AI MCP Server for Apache Solr",
                "org.opencontainers.image.version" to version.toString(),
                "org.opencontainers.image.vendor" to "Apache Software Foundation",
                "org.opencontainers.image.licenses" to "Apache-2.0",
                "io.modelcontextprotocol.server.name" to "io.github.apache/solr-mcp",
            ),
        )
    }
}

// Jib's tasks read Task.project at execution time, which the configuration cache rejects.
// Opt them out so jibDockerBuild/jib work with org.gradle.configuration-cache=true; every
// other task keeps using the cache.
tasks.withType<com.google.cloud.tools.jib.gradle.JibTask>().configureEach {
    notCompatibleWithConfigurationCache("Jib reads Task.project at execution time")
}

tasks.bootBuildImage {
    if (nativeBuild) {
        imageName.set("solr-mcp:$version-native-$nativeProfile")
        tags.set(listOf("solr-mcp:latest-native-$nativeProfile"))
        environment.set(
            mapOf(
                "BP_JVM_VERSION" to "25",
                "BP_NATIVE_IMAGE_BUILD_ARGUMENTS" to nativeImageBuildArgs.joinToString(" "),
                "SPRING_PROFILES_ACTIVE" to nativeProfile,
                "BPE_DEFAULT_PROFILES" to nativeProfile,
                "BPE_DEFAULT_SPRING_DOCKER_COMPOSE_ENABLED" to "false",
            ),
        )
    }
    // When -Pnative is not set, this task is unreachable (graalvm-native plugin
    // not applied → Spring Boot's auto-config doesn't extend bootBuildImage for
    // native, but the task still exists). We use Jib for JVM images, so this
    // branch is intentionally a no-op rather than producing a confusing image.
}

// ─────────────────────────────────────────────────────────────────────────────
// GraalVM Native Image configuration (only applied when -Pnative is set)
// ─────────────────────────────────────────────────────────────────────────────
// The `org.graalvm.buildtools.native` plugin registers `nativeCompile` and
// `nativeTest` tasks and triggers Spring Boot's bootBuildImage to use the
// Paketo native-image buildpack.
//
// AOT runs with a single pinned profile ($nativeProfile, default stdio). The
// http profile sets spring.main.web-application-type=servlet, which Spring AOT
// bakes in at build time — activating both profiles produces a binary that
// always starts Tomcat regardless of runtime PROFILES, breaking STDIO. There is
// no way to defer the choice to runtime in a native image, so each binary is
// pinned to one transport and we build one native image per profile
// (solr-mcp:<v>-native-stdio and solr-mcp:<v>-native-http).
if (nativeBuild) {
    extensions.configure<org.graalvm.buildtools.gradle.dsl.GraalVMExtension>("graalvmNative") {
        binaries {
            named("main") {
                imageName.set("solr-mcp")
                buildArgs.addAll(nativeImageBuildArgs)
            }
            named("test") {
                // Test binary inherits OTel --initialize-at-build-time entries from the
                // shared args (filtering out --no-fallback and -H:+ReportExceptionStackTraces),
                // plus test-specific SDK entries.
                buildArgs.addAll(
                    nativeImageBuildArgs.filter { it.startsWith("--initialize-at-build-time=") },
                )
                buildArgs.addAll(
                    // opentelemetry-sdk-testing adds a ServiceLoader provider
                    // (SettableContextStorageProvider) loaded at build time.
                    "--initialize-at-build-time=io.opentelemetry.sdk",
                    // AndroidFriendlyRandomHolder creates a java.util.Random in <clinit>,
                    // which GraalVM forbids in the image heap (stale seed).
                    "--initialize-at-run-time=io.opentelemetry.sdk.internal.AndroidFriendlyRandomHolder",
                    // ShowsSampleDataTest reads this fixture from the classpath. It is a
                    // test resource, so it belongs here and not in nativeImageBuildArgs,
                    // which feeds the shipped binary and the published images.
                    "-H:IncludeResources=shows-markdown\\.md",
                )
            }
        }
    }
    tasks.named<JavaExec>("processAot") {
        args("--spring.profiles.active=$nativeProfile")
    }
}

// WAR for Solr's own Jetty (prototype, #346)
// ==========================================
// The `war` plugin is not applied on purpose: Jib and bootBuildImage detect it and would package
// the WAR instead of the JAR. A plain War task has no such effect.

// Solr's Jetty cannot find ServletInitializer without these jars. They go into Solr's server/lib,
// not into the WAR, and the Jetty ones must match Solr's Jetty version. The comments say what
// happened on Solr 10.1 when only that jar was missing.
val solrJettyJars = configurations.create("solrJettyJars") { isTransitive = false }

dependencies {
    val solrJettyVersion = "12.0.34" // Solr 10.0 and 10.1

    // Scans the WAR and calls Spring. Missing: Spring never starts, with no error (404).
    solrJettyJars("org.eclipse.jetty.ee10:jetty-ee10-annotations:$solrJettyVersion")
    // Reads the class files. Missing: NoClassDefFoundError ClassVisitor (503).
    solrJettyJars("org.ow2.asm:asm:9.10.1")
    // The scanner also handles @Resource. Missing: NoClassDefFoundError Resource (503).
    solrJettyJars("jakarta.annotation:jakarta.annotation-api:3.0.0")
    // The scanner refers to PlusConfiguration. Missing: the scanner cannot load (404).
    solrJettyJars("org.eclipse.jetty.ee10:jetty-ee10-plus:$solrJettyVersion")
    // Used by jetty-ee10-plus. Missing: NoClassDefFoundError Transaction (503, also for /solr).
    solrJettyJars("org.eclipse.jetty:jetty-plus:$solrJettyVersion")
    // Used by jetty-plus. Missing: NoClassDefFoundError ContextFactory (503, also for /solr).
    solrJettyJars("org.eclipse.jetty:jetty-jndi:$solrJettyVersion")

    // The first prototype also added asm-commons and asm-tree. It works without them.
}

tasks.register<Sync>("solrJettyJars") {
    description = "Collects the jars Solr's Jetty needs to scan the WAR."
    group = LifecycleBasePlugin.BUILD_GROUP
    from(solrJettyJars)
    into(layout.buildDirectory.dir("solr-jetty-jars"))
}

val solrWar =
    tasks.register<War>("solrWar") {
        description = "Assembles the WAR that runs inside Solr's Jetty."
        group = LifecycleBasePlugin.BUILD_GROUP
        classpath(
            sourceSets.main.get().output,
            // Solr's Jetty is the server, so leave out the embedded one.
            configurations.productionRuntimeClasspath.get().filter { "tomcat" !in it.name },
        )
        metaInf {
            from("src/war/jetty") { into("jetty") }
        }
    }

tasks.assemble {
    dependsOn(solrWar)
}
