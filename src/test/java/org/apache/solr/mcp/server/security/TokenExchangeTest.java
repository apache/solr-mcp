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
package org.apache.solr.mcp.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.solr.client.solrj.request.QueryRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class TokenExchangeTest {

  private final List<String> exchanges = new CopyOnWriteArrayList<>();
  private HttpServer identityProvider;
  private TokenExchange tokenExchange;
  private String issuedAudience = "solr";
  private int lifetimeSeconds = 300;

  @BeforeEach
  void startIdentityProvider() throws IOException {
    identityProvider =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    identityProvider.createContext(
        "/token",
        exchange -> {
          exchanges.add(
              URLDecoder.decode(
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                  StandardCharsets.UTF_8));
          byte[] body =
              """
              {"access_token":"%s","token_type":"Bearer","expires_in":%d,
               "issued_token_type":"urn:ietf:params:oauth:token-type:access_token"}"""
                  .formatted(solrToken(exchanges.size()), lifetimeSeconds)
                  .getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    identityProvider.start();
    tokenExchange =
        new TokenExchange(
            ClientRegistration.withRegistrationId("solr")
                .clientId("solr-mcp")
                .clientSecret("test-only")
                .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
                .tokenUri("http://localhost:" + identityProvider.getAddress().getPort() + "/token")
                .build(),
            "solr");
  }

  @AfterEach
  void stop() {
    SecurityContextHolder.clearContext();
    identityProvider.stop(0);
  }

  @Test
  void sendsTheExchangedTokenToSolr() {
    assertThat(authorizationFor("caller-1")).isEqualTo("Bearer " + solrToken(1));
    assertThat(exchanges)
        .singleElement()
        .asString()
        .contains(
            "subject_token=caller-1",
            "subject_token_type=urn:ietf:params:oauth:token-type:access_token",
            "audience=solr");
  }

  @Test
  void reusesASolrTokenOnlyForTheSameCallerToken() {
    String first = authorizationFor("caller-1");

    assertThat(authorizationFor("caller-1")).isEqualTo(first);
    assertThat(exchanges).hasSize(1);
    // The same user with another token.
    assertThat(authorizationFor("caller-2")).isNotEqualTo(first);
    assertThat(exchanges).hasSize(2);
  }

  @Test
  void exchangesAgainWhenTheSolrTokenIsAboutToExpire() {
    lifetimeSeconds = 30;
    authorizationFor("caller-1");
    authorizationFor("caller-1");

    assertThat(exchanges).hasSize(2);
  }

  @Test
  void refusesATokenIssuedForAnotherService() {
    issuedAudience = "other";

    assertThatIllegalStateException()
        .isThrownBy(() -> authorizationFor("caller-1"))
        .withMessageContaining("issued no token for Solr");
  }

  @Test
  void failsWithoutACaller() {
    QueryRequest request = new QueryRequest();

    assertThatIllegalStateException().isThrownBy(() -> tokenExchange.applyTo(request));
    assertThat(exchanges).isEmpty();
  }

  private String authorizationFor(String callerToken) {
    Jwt jwt =
        Jwt.withTokenValue(callerToken)
            .header("alg", "none")
            .subject("alice")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(300))
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    QueryRequest request = new QueryRequest();
    tokenExchange.applyTo(request);
    return request.getHeaders().get("Authorization");
  }

  private String solrToken(int number) {
    try {
      SignedJWT token =
          new SignedJWT(
              new JWSHeader(JWSAlgorithm.HS256),
              new JWTClaimsSet.Builder().audience(issuedAudience).jwtID("" + number).build());
      token.sign(new MACSigner(new byte[32]));
      return token.serialize();
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
  }
}
