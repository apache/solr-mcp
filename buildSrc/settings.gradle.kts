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

// buildSrc is a separate build with its own settings, so it declares its own repositories
// and imports the root version catalog itself.
dependencyResolutionManagement {
    repositories {
        // The Plugin Portal hosts the Apache RAT plugin marker (not published to Maven
        // Central). It serves only the RAT plugin's own groups; everything else, including
        // the plugin's dependencies, resolves from Maven Central.
        exclusiveContent {
            forRepository { gradlePluginPortal() }
            filter {
                includeGroup("org.nosphere.apache.rat")
                includeGroup("org.nosphere.apache")
            }
        }
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
