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
package org.apache.solr.mcp.server.containerization;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.json.JsonContent;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Runs the WAR inside stock Solr images, with the jars Jetty needs to scan the WAR added. */
@Tag("docker-integration")
class SolrWarIntegrationTest {

  private static final int SOLR_PORT = 8983;
  private static final String SERVER_DIR = "/opt/solr/server/";
  private static final Path JETTY_FILES = Path.of("src/war/jetty").toAbsolutePath();

  private final HttpClient httpClient = HttpClient.newHttpClient();

  @ParameterizedTest
  @ValueSource(strings = {"solr:10.0.0", "solr:10.1.0"})
  void servesMcpInsideSolr(String image) throws Exception {
    try (GenericContainer<?> solr = solrWithWar(image)) {
      solr.withEnv("HTTP_SECURITY_ENABLED", "false")
          .withCommand("solr-foreground", "--jettyconfig", "--module=mcp")
          .start();

      JsonContent created = callTool(solr, "create-collection", "{\"name\":\"books\"}");
      assertThat(created).extractingPath("$.result.isError").isEqualTo(false);

      JsonContent collections = callTool(solr, "list-collections", "{}");
      assertThat(collections).extractingPath("$.result.isError").isEqualTo(false);
      assertThat(collections)
          .extractingPath("$.result.content[0].text")
          .isEqualTo("[{\"name\":\"books\"}]");

      assertThat(get(solr, "/solr-mcp/actuator/health").statusCode()).isEqualTo(200);
      assertThat(get(solr, "/solr-mcp/actuator/loggers").statusCode()).isEqualTo(404);
    }
  }

  @Test
  void deniesToolCallsUntilSecurityIsConfigured() throws Exception {
    try (GenericContainer<?> solr = solrWithWar("solr:10.1.0")) {
      solr.withCommand("solr-foreground", "--jettyconfig", "--module=mcp").start();

      assertThat(callTool(solr, "list-collections", "{}"))
          .extractingPath("$.result.isError")
          .isEqualTo(true);
    }
  }

  @Test
  void isOffUnlessTheModuleIsEnabled() throws Exception {
    try (GenericContainer<?> solr = solrWithWar("solr:10.1.0")) {
      solr.start();

      assertThat(get(solr, "/solr-mcp/actuator/health").statusCode()).isEqualTo(404);
    }
  }

  @Test
  void failedWarLeavesSolrRunning() throws Exception {
    try (GenericContainer<?> solr = solrWithWar("solr:10.1.0")) {
      solr.withEnv("MCP_SOLR_URL", "not-a-url")
          .withCommand("solr-foreground", "--jettyconfig", "--module=mcp")
          .start();

      assertThat(get(solr, "/solr-mcp/actuator/health").statusCode()).isEqualTo(503);
      assertThat(get(solr, "/solr/admin/info/system").statusCode()).isEqualTo(200);
    }
  }

  private static GenericContainer<?> solrWithWar(String image) {
    return new GenericContainer<>(DockerImageName.parse(image))
        .withExposedPorts(SOLR_PORT)
        .withCopyFileToContainer(
            MountableFile.forHostPath(System.getProperty("solr.mcp.war")),
            SERVER_DIR + "solr-mcp/solr-mcp.war")
        .withCopyFileToContainer(
            MountableFile.forHostPath(JETTY_FILES.resolve("modules/mcp.mod")),
            SERVER_DIR + "modules/mcp.mod")
        .withCopyFileToContainer(
            MountableFile.forHostPath(JETTY_FILES.resolve("etc/jetty-mcp.xml")),
            SERVER_DIR + "etc/jetty-mcp.xml")
        .withCopyFileToContainer(
            MountableFile.forHostPath(System.getProperty("solr.mcp.jetty.jars")),
            SERVER_DIR + "lib")
        .waitingFor(
            Wait.forHttp("/solr/admin/info/system")
                .forPort(SOLR_PORT)
                .withStartupTimeout(Duration.ofMinutes(2)));
  }

  private JsonContent callTool(GenericContainer<?> solr, String tool, String arguments)
      throws IOException, InterruptedException {
    String body =
        """
        {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":%s}}"""
            .formatted(tool, arguments);
    HttpRequest request =
        HttpRequest.newBuilder(uri(solr, "/solr-mcp/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return new JsonContent(response.body());
  }

  private HttpResponse<String> get(GenericContainer<?> solr, String path)
      throws IOException, InterruptedException {
    return httpClient.send(
        HttpRequest.newBuilder(uri(solr, path)).build(), HttpResponse.BodyHandlers.ofString());
  }

  private static URI uri(GenericContainer<?> solr, String path) {
    return URI.create("http://" + solr.getHost() + ":" + solr.getMappedPort(SOLR_PORT) + path);
  }
}
