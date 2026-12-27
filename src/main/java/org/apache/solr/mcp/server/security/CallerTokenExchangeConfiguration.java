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

import org.apache.solr.mcp.server.config.CallerAuthorization;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.util.Assert;

/**
 * Calls Solr with a token of the caller. {@link HttpSecurityConfiguration} still secures {@code
 * /mcp}. Without a mode, Solr is called with the configured account.
 */
@Configuration
@Profile("http")
@ConditionalOnProperty("mcp.solr.auth-mode")
class CallerTokenExchangeConfiguration {

  /** How the caller is identified to Solr. Any other value stops the server. */
  enum Mode {
    /** The caller's token is exchanged for one issued for Solr. */
    TOKEN_EXCHANGE
  }

  CallerTokenExchangeConfiguration(
      @Value("${mcp.solr.auth-mode}") Mode mode,
      @Value("${http.security.enabled:true}") boolean securityEnabled) {
    Assert.state(securityEnabled, () -> mode + " needs http.security.enabled=true, the default");
  }

  @Bean
  CallerAuthorization callerAuthorization(
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
      @Value("${mcp.solr.exchange.client-id}") String clientId,
      @Value("${mcp.solr.exchange.client-secret}") String clientSecret,
      @Value("${mcp.solr.exchange.audience}") String audience) {
    return new TokenExchange(
        ClientRegistrations.fromIssuerLocation(issuer)
            .registrationId("solr")
            .clientId(clientId)
            .clientSecret(clientSecret)
            .authorizationGrantType(AuthorizationGrantType.TOKEN_EXCHANGE)
            .build(),
        audience);
  }
}
