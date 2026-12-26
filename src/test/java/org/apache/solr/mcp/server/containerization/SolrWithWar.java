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
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Solr with the WAR enabled. It starts without a login, so that a test can add collections. */
final class SolrWithWar extends GenericContainer<SolrWithWar> {

  static final int SOLR_PORT = 8983;

  private static final String SERVER_DIR = "/opt/solr/server/";
  private static final Path JETTY_FILES = Path.of("src/war/jetty").toAbsolutePath();

  private final HttpClient httpClient = HttpClient.newHttpClient();

  SolrWithWar() {
    super("solr:10.1.0");
    withExposedPorts(SOLR_PORT);
    withCopyFileToContainer(
        MountableFile.forHostPath(System.getProperty("solr.mcp.war")),
        SERVER_DIR + "solr-mcp/solr-mcp.war");
    withCopyFileToContainer(
        MountableFile.forHostPath(JETTY_FILES.resolve("modules/mcp.mod")),
        SERVER_DIR + "modules/mcp.mod");
    withCopyFileToContainer(
        MountableFile.forHostPath(JETTY_FILES.resolve("etc/jetty-mcp.xml")),
        SERVER_DIR + "etc/jetty-mcp.xml");
    withCommand("solr-foreground", "--jettyconfig", "--module=mcp");
    waitingFor(
        Wait.forHttp("/solr-mcp/actuator/health")
            .forPort(SOLR_PORT)
            .withStartupTimeout(Duration.ofMinutes(2)));
  }

  /** Creates a collection directly in Solr. */
  void createCollection(String name) throws IOException, InterruptedException {
    assertThat(get("/solr/admin/collections?action=CREATE&numShards=1&name=" + name).statusCode())
        .isEqualTo(200);
  }

  /** Installs a {@code security.json} from the test resources and waits until Solr uses it. */
  void enableSecurity(String resource) throws IOException, InterruptedException {
    copyFileToContainer(
        MountableFile.forClasspathResource("solr-war/" + resource), "/tmp/security.json");
    ExecResult result =
        execInContainer(
            "solr",
            "zk",
            "cp",
            "file:/tmp/security.json",
            "zk:/security.json",
            "-z",
            "localhost:9983");
    assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    await()
        .atMost(Duration.ofSeconds(30))
        .until(() -> get("/solr/public/select?q=*:*").statusCode() == 401);
  }

  HttpResponse<String> search(String collection, @Nullable String authorization)
      throws IOException, InterruptedException {
    return callTool(
        "search", "{\"collection\":\"%s\",\"query\":\"*:*\"}".formatted(collection), authorization);
  }

  /** {@link #search} for use in a stream. */
  HttpResponse<String> searchUnchecked(String collection, String authorization) {
    try {
      return search(collection, authorization);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  HttpResponse<String> callTool(String tool, String arguments, @Nullable String authorization)
      throws IOException, InterruptedException {
    String body =
        """
        {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"%s","arguments":%s}}"""
            .formatted(tool, arguments);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(uri("/solr-mcp/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (authorization != null) {
      request.header("Authorization", authorization);
    }
    return httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> get(String path) throws IOException, InterruptedException {
    return httpClient.send(
        HttpRequest.newBuilder(uri(path)).build(), HttpResponse.BodyHandlers.ofString());
  }

  /** Whether the tool ran and Solr allowed it. */
  static boolean succeeded(HttpResponse<String> response) {
    return response.statusCode() == 200
        && Boolean.FALSE.equals(JsonPath.read(response.body(), "$.result.isError"));
  }

  /** Whether the tool ran and Solr denied it. */
  static boolean denied(HttpResponse<String> response) {
    return response.statusCode() == 200 && response.body().contains("Solr denied access");
  }

  private URI uri(String path) {
    return URI.create("http://" + getHost() + ":" + getMappedPort(SOLR_PORT) + path);
  }
}
