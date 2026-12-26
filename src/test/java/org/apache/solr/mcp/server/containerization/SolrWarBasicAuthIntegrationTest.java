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

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Passes the caller's BasicAuth to a Solr with logins. {@code admin} may do everything and {@code
 * alice} may only use the collection {@code public}.
 */
@Tag("docker-integration")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SolrWarBasicAuthIntegrationTest {

  private static final String ADMIN = basic("admin", "adminpw");
  private static final String ALICE = basic("alice", "alicepw");

  private enum Mode {
    BASIC("basic"),
    BASIC_OPTIONAL("basic-optional");

    private final SolrWithWar solr;

    Mode(String value) {
      solr = new SolrWithWar().withEnv("MCP_SOLR_AUTH_MODE", value);
    }
  }

  @BeforeAll
  void startSolr() throws Exception {
    for (Mode mode : Mode.values()) {
      mode.solr.start();
      mode.solr.createCollection("public");
      mode.solr.createCollection("secret");
    }
    // Solr has no login yet: a call without credentials works only where they are optional.
    assertThat(Mode.BASIC.solr.search("secret", null).statusCode()).isEqualTo(401);
    assertThat(SolrWithWar.succeeded(Mode.BASIC_OPTIONAL.solr.search("secret", null))).isTrue();

    for (Mode mode : Mode.values()) {
      mode.solr.enableSecurity("basic-auth-security.json");
    }
  }

  @AfterAll
  void stopSolr() {
    for (Mode mode : Mode.values()) {
      mode.solr.stop();
    }
  }

  @ParameterizedTest
  @EnumSource(Mode.class)
  void eachUserHasTheirOwnSolrPermissions(Mode mode) throws Exception {
    assertThat(SolrWithWar.succeeded(mode.solr.search("public", ALICE))).isTrue();
    assertThat(SolrWithWar.denied(mode.solr.search("secret", ALICE))).isTrue();
    assertThat(
            SolrWithWar.denied(mode.solr.callTool("create-collection", "{\"name\":\"a\"}", ALICE)))
        .isTrue();

    assertThat(SolrWithWar.succeeded(mode.solr.search("secret", ADMIN))).isTrue();
    assertThat(
            SolrWithWar.succeeded(
                mode.solr.callTool("create-collection", "{\"name\":\"b\"}", ADMIN)))
        .isTrue();
  }

  @ParameterizedTest
  @EnumSource(Mode.class)
  void solrRejectsAWrongPassword(Mode mode) throws Exception {
    assertThat(SolrWithWar.denied(mode.solr.search("public", basic("alice", "wrong")))).isTrue();
  }

  @ParameterizedTest
  @EnumSource(Mode.class)
  void refusesABearerToken(Mode mode) throws Exception {
    assertThat(mode.solr.search("public", "Bearer token").statusCode()).isEqualTo(401);
  }

  @Test
  void aCallWithoutCredentialsGetsNoAccess() throws Exception {
    HttpResponse<String> refused = Mode.BASIC.solr.search("public", null);
    assertThat(refused.statusCode()).isEqualTo(401);
    assertThat(refused.headers().firstValue("WWW-Authenticate"))
        .hasValueSatisfying(challenge -> assertThat(challenge).startsWith("Basic realm=\"solr\""));
    assertThat(SolrWithWar.denied(Mode.BASIC_OPTIONAL.solr.search("public", null))).isTrue();
  }

  @ParameterizedTest
  @EnumSource(Mode.class)
  void parallelCallsKeepTheirOwnIdentity(Mode mode) {
    assertThat(
            IntStream.range(0, 200)
                .parallel()
                .filter(
                    call -> {
                      boolean admin = call % 2 == 0;
                      HttpResponse<String> response =
                          mode.solr.searchUnchecked("secret", admin ? ADMIN : ALICE);
                      return admin
                          ? !SolrWithWar.succeeded(response)
                          : !SolrWithWar.denied(response);
                    }))
        .isEmpty();
  }

  private static String basic(String user, String password) {
    return "Basic "
        + Base64.getEncoder()
            .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
  }
}
