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

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.mcp.server.config.CallerAuthorization;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.OAuth2AuthorizationContext;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.TokenExchangeOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.endpoint.RestClientTokenExchangeTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/** Exchanges the caller's validated token for one issued for Solr (RFC 8693). */
final class TokenExchange implements CallerAuthorization {

  private static final Logger LOG = LoggerFactory.getLogger(TokenExchange.class);

  private final ClientRegistration registration;
  private final String audience;
  private final TokenExchangeOAuth2AuthorizedClientProvider provider =
      new TokenExchangeOAuth2AuthorizedClientProvider();

  /**
   * The Solr tokens by the caller's token. Spring's own store is keyed by user name, so a token
   * that may not be exchanged would get the Solr token of the same user's other token.
   */
  private final Map<String, OAuth2AuthorizedClient> solrTokens = new ConcurrentHashMap<>();

  TokenExchange(ClientRegistration registration, String audience) {
    this.registration = registration;
    this.audience = audience;
    RestClientTokenExchangeTokenResponseClient client =
        new RestClientTokenExchangeTokenResponseClient();
    client.addParametersConverter(
        grant -> {
          MultiValueMap<String, String> parameters = new LinkedMultiValueMap<>();
          parameters.add("audience", audience);
          return parameters;
        });
    provider.setAccessTokenResponseClient(client);
    provider.setSubjectTokenResolver(TokenExchange::callerToken);
  }

  @Override
  public void applyTo(SolrRequest<?> request) {
    if (!(SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken caller)) {
      throw new IllegalStateException("No caller token to exchange for Solr");
    }
    Instant now = Instant.now();
    solrTokens.values().removeIf(token -> now.isAfter(token.getAccessToken().getExpiresAt()));
    OAuth2AuthorizedClient solrToken =
        solrTokens.compute(
            caller.getToken().getTokenValue(), (token, current) -> authorize(caller, current));
    request.addHeader(
        HttpHeaders.AUTHORIZATION, "Bearer " + solrToken.getAccessToken().getTokenValue());
  }

  private OAuth2AuthorizedClient authorize(
      JwtAuthenticationToken caller, @Nullable OAuth2AuthorizedClient current) {
    OAuth2AuthorizationContext.Builder context =
        current == null
            ? OAuth2AuthorizationContext.withClientRegistration(registration)
            : OAuth2AuthorizationContext.withAuthorizedClient(current);
    OAuth2AuthorizedClient exchanged;
    try {
      exchanged = provider.authorize(context.principal(caller).build());
    } catch (ClientAuthorizationException e) {
      LOG.warn("Token exchange refused: {}", e.getError().getErrorCode());
      throw new IllegalStateException("The identity provider refused access to Solr");
    }
    if (exchanged != null) {
      requireIssuedForSolr(caller.getToken(), exchanged.getAccessToken());
      return exchanged;
    }
    if (current == null) {
      throw new IllegalStateException("The caller's token was not exchanged");
    }
    return current;
  }

  /** Spring would send a {@link Jwt} as token type "jwt". The caller's token is an access token. */
  private static OAuth2AccessToken callerToken(OAuth2AuthorizationContext context) {
    Jwt token = ((JwtAuthenticationToken) context.getPrincipal()).getToken();
    return new OAuth2AccessToken(
        OAuth2AccessToken.TokenType.BEARER,
        token.getTokenValue(),
        token.getIssuedAt(),
        token.getExpiresAt());
  }

  private void requireIssuedForSolr(Jwt callerToken, OAuth2AccessToken solrToken) {
    try {
      JWTClaimsSet claims = SignedJWT.parse(solrToken.getTokenValue()).getJWTClaimsSet();
      if (!claims.getAudience().contains(audience)
          || solrToken.getTokenValue().equals(callerToken.getTokenValue())) {
        throw new IllegalStateException("The identity provider issued no token for Solr");
      }
    } catch (ParseException e) {
      LOG.warn("The Solr token is no JWT", e);
      throw new IllegalStateException("The identity provider issued no token for Solr");
    }
  }
}
