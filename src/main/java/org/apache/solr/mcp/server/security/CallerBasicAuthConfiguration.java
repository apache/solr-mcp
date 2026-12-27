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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.mcp.server.config.CallerAuthorization;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.Assert;

/**
 * Secures {@code /mcp} with the caller's BasicAuth and passes those credentials to Solr, which
 * checks them. Without a mode, {@link HttpSecurityConfiguration} secures {@code /mcp} and Solr is
 * called with the configured account.
 */
@Configuration
@Profile("http")
@ConditionalOnProperty("mcp.solr.auth-mode")
class CallerBasicAuthConfiguration {

  /** What happens to a call without credentials. */
  enum Mode {
    /** The call is refused. */
    BASIC,
    /** Solr is called without credentials. */
    BASIC_OPTIONAL
  }

  /**
   * Every caller gets all MCP scopes. The tools require them, but in this mode Solr alone decides
   * what the caller may do.
   */
  private static final String[] ALL_SCOPES = {
    "SCOPE_solr:read", "SCOPE_solr:write", "SCOPE_solr:admin"
  };

  private final Mode mode;

  CallerBasicAuthConfiguration(
      @Value("${mcp.solr.auth-mode}") Mode mode,
      @Value("${http.security.enabled:true}") boolean securityEnabled) {
    Assert.state(
        securityEnabled, "mcp.solr.auth-mode needs http.security.enabled=true, the default");
    this.mode = mode;
  }

  @Bean
  @Order(1)
  SecurityFilterChain callerBasicAuthFilterChain(
      HttpSecurity http, HttpSecurityConfiguration httpSecurity) {
    if (mode == Mode.BASIC_OPTIONAL) {
      http.anonymous(anonymous -> anonymous.authorities(ALL_SCOPES));
    }
    return http.securityMatcher("/mcp")
        .authorizeHttpRequests(
            auth -> {
              if (mode == Mode.BASIC_OPTIONAL) {
                // Any other scheme, such as a bearer token, is refused and not treated as
                // anonymous.
                auth.requestMatchers(
                        request -> request.getHeader(HttpHeaders.AUTHORIZATION) == null)
                    .permitAll();
              }
              auth.anyRequest().authenticated();
            })
        .httpBasic(
            basic ->
                basic.authenticationEntryPoint(CallerBasicAuthConfiguration::askForCredentials))
        .authenticationManager(CallerBasicAuthConfiguration::accept)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .cors(cors -> cors.configurationSource(httpSecurity.corsConfigurationSource()))
        .csrf(CsrfConfigurer::disable)
        .build();
  }

  @Bean
  CallerAuthorization callerAuthorization() {
    return CallerBasicAuthConfiguration::addCredentials;
  }

  /** Accepts any credentials and keeps the password, because Solr is the one that checks them. */
  private static Authentication accept(Authentication credentials) {
    return UsernamePasswordAuthenticationToken.authenticated(
        credentials.getName(),
        credentials.getCredentials(),
        AuthorityUtils.createAuthorityList(ALL_SCOPES));
  }

  /**
   * Sets the status itself. {@code BasicAuthenticationEntryPoint} calls {@code sendError}, and the
   * container then dispatches to {@code /error}, where the other filter chain answers 403.
   */
  private static void askForCredentials(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException failure) {
    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"solr\", charset=\"UTF-8\"");
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
  }

  private static void addCredentials(SolrRequest<?> request) {
    switch (SecurityContextHolder.getContext().getAuthentication()) {
      case UsernamePasswordAuthenticationToken caller ->
          request.setBasicAuthCredentials(caller.getName(), (String) caller.getCredentials());
      case AnonymousAuthenticationToken ignored -> {
        // The filter chain lets an anonymous caller through only in the mode basic-optional.
      }
      case null, default -> throw new IllegalStateException("No caller for Solr");
    }
  }
}
