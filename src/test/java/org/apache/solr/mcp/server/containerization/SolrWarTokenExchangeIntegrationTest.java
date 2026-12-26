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

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * Exchanges the caller's token for a Solr token. In Keycloak, {@code alice} may use the collection
 * {@code public} and {@code bob} the collection {@code secret}.
 */
@Tag("docker-integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SolrWarTokenExchangeIntegrationTest {

  private static final int KEYCLOAK_PORT = 8080;
  private static final String REALM = "/realms/solr";

  /** The host name inside the Docker network, so that all tokens name the same issuer. */
  private static final String KEYCLOAK_URL = "http://keycloak:" + KEYCLOAK_PORT;

  private final HttpClient httpClient = HttpClient.newHttpClient();
  private final Network network = Network.newNetwork();
  private GenericContainer<?> keycloak;
  private SolrWithWar solr;

  @BeforeAll
  void startKeycloakAndSolr() throws Exception {
    // The realm issues tokens for the MCP server's URL, so the port must be known up front.
    int solrPort = freePort();
    String realm =
        new ClassPathResource("solr-war/keycloak-realm.json")
            .getContentAsString(StandardCharsets.UTF_8)
            .replace("MCP_SERVER_URL", "http://localhost:" + solrPort + "/solr-mcp/mcp");
    // Standard token exchange needs Keycloak 26.2.
    keycloak =
        new GenericContainer<>("quay.io/keycloak/keycloak:26.2")
            .withNetwork(network)
            .withNetworkAliases("keycloak")
            .withEnv("KC_HOSTNAME", KEYCLOAK_URL)
            .withCopyToContainer(
                Transferable.of(realm), "/opt/keycloak/data/import/solr-realm.json")
            .withCommand("start-dev", "--import-realm")
            .withExposedPorts(KEYCLOAK_PORT)
            .waitingFor(
                Wait.forHttp(REALM + "/.well-known/openid-configuration")
                    .forPort(KEYCLOAK_PORT)
                    .withStartupTimeout(Duration.ofMinutes(3)));
    keycloak.start();

    solr =
        new SolrWithWar()
            .withNetwork(network)
            .withEnv("SOLR_MODULES", "jwt-auth")
            // Only for this test: Solr refuses an identity provider without TLS by default.
            .withEnv("SOLR_OPTS", "-Dsolr.auth.jwt.outbound.http.enabled=true")
            .withEnv("OAUTH2_ISSUER_URI", KEYCLOAK_URL + REALM)
            .withEnv("MCP_SOLR_AUTH_MODE", "token-exchange")
            .withEnv("MCP_SOLR_EXCHANGE_CLIENT_ID", "solr-mcp")
            .withEnv("MCP_SOLR_EXCHANGE_CLIENT_SECRET", "test-only-secret")
            .withEnv("MCP_SOLR_EXCHANGE_AUDIENCE", "solr");
    solr.setPortBindings(List.of(solrPort + ":" + SolrWithWar.SOLR_PORT));
    solr.start();
    solr.createCollection("public");
    solr.createCollection("secret");
    solr.enableSecurity("jwt-security.json");
  }

  @AfterAll
  void stop() {
    if (solr != null) {
      solr.stop();
    }
    if (keycloak != null) {
      keycloak.stop();
    }
    network.close();
  }

  @Test
  void eachUserHasTheirOwnSolrPermissions() throws Exception {
    String alice = token("alice", "chat");
    String bob = token("bob", "chat");

    assertThat(SolrWithWar.succeeded(solr.search("public", alice))).isTrue();
    assertThat(SolrWithWar.denied(solr.search("secret", alice))).isTrue();
    assertThat(SolrWithWar.succeeded(solr.search("secret", bob))).isTrue();
    assertThat(SolrWithWar.denied(solr.search("public", bob))).isTrue();
  }

  /** The tokens carry only {@code solr:read}, so the MCP scopes still apply. */
  @Test
  void scopesStillLimitTheTools() throws Exception {
    HttpResponse<String> response =
        solr.callTool("create-collection", "{\"name\":\"x\"}", token("alice", "chat"));

    assertThat(response.body()).contains("Access Denied");
  }

  @Test
  void solrRefusesTheTokenIssuedForTheMcpServer() throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:"
                        + solr.getMappedPort(SolrWithWar.SOLR_PORT)
                        + "/solr/public/select?q=*:*"))
            .header("Authorization", token("alice", "chat"))
            .build();

    assertThat(httpClient.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
        .isEqualTo(401);
  }

  @Test
  void theMcpServerRefusesATokenIssuedForAnotherApplication() throws Exception {
    assertThat(solr.search("public", token("alice", "other-app")).statusCode()).isEqualTo(401);
  }

  @Test
  void aRefusedExchangeFailsTheCall() throws Exception {
    HttpResponse<String> response = solr.search("public", token("alice", "chat-noexchange"));

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(SolrWithWar.succeeded(response)).isFalse();
    assertThat(solr.getLogs()).contains("Token exchange refused");
  }

  @Test
  void aCallWithoutATokenGetsNoAccess() throws Exception {
    assertThat(solr.search("public", null).body()).contains("Access Denied");
  }

  @Test
  void parallelCallsKeepTheirOwnIdentity() throws Exception {
    String alice = token("alice", "chat");
    String bob = token("bob", "chat");

    assertThat(
            IntStream.range(0, 200)
                .parallel()
                .filter(
                    call -> {
                      boolean allowed = call % 2 == 0;
                      HttpResponse<String> response =
                          solr.searchUnchecked("secret", allowed ? bob : alice);
                      return allowed
                          ? !SolrWithWar.succeeded(response)
                          : !SolrWithWar.denied(response);
                    }))
        .isEmpty();
  }

  private String token(String user, String client) throws IOException, InterruptedException {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://%s:%d%s/protocol/openid-connect/token"
                        .formatted(
                            keycloak.getHost(), keycloak.getMappedPort(KEYCLOAK_PORT), REALM)))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    "grant_type=password&client_id=%s&username=%s&password=%s"
                        .formatted(client, user, user)))
            .build();
    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return "Bearer " + JsonPath.read(response.body(), "$.access_token");
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
