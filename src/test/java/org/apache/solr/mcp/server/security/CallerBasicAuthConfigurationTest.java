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

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.apache.solr.client.solrj.request.QueryRequest;
import org.apache.solr.mcp.server.config.CallerAuthorization;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.FilterChainProxy;

@DisabledInNativeImage // WebApplicationContextRunner needs runtime proxies.
class CallerBasicAuthConfigurationTest {

  private final WebApplicationContextRunner contextRunner =
      new WebApplicationContextRunner()
          .withInitializer(
              context -> {
                context.getEnvironment().addActiveProfile("http");
                // SpringApplication sets this too. It converts the mode.
                context.getBeanFactory().setConversionService(new ApplicationConversionService());
              })
          .withUserConfiguration(
              HttpSecurityConfiguration.class, CallerBasicAuthConfiguration.class)
          .withPropertyValues("mcp.cors.allowed-origins=http://localhost:6274");

  private final QueryRequest solrRequest = new QueryRequest();
  private boolean toolCalled;

  @ParameterizedTest
  @CsvSource({
    "basic, alice:secret, alice, secret",
    "basic-optional, alice:secret, alice, secret",
    "basic, zoë:pa:ss wörd, zoë, pa:ss wörd"
  })
  void sendsTheCallersCredentialsToSolr(
      String mode, String credentials, String user, String password) {
    MockHttpServletResponse response = call(mode, basic(credentials));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getCookies()).isEmpty();
    assertThat(solrRequest.getBasicAuthUser()).isEqualTo(user);
    assertThat(solrRequest.getBasicAuthPassword()).isEqualTo(password);
  }

  @Test
  void asksForCredentialsWhenTheyAreRequired() {
    MockHttpServletResponse response = call("basic", null);

    assertThat(response.getStatus()).isEqualTo(401);
    assertThat(response.getHeader("WWW-Authenticate")).startsWith("Basic realm=\"solr\"");
    assertThat(response.getCookies()).isEmpty();
    assertThat(toolCalled).isFalse();
  }

  @Test
  void callsSolrAnonymouslyWhenCredentialsAreOptional() {
    assertThat(call("basic-optional", null).getStatus()).isEqualTo(200);
    assertThat(toolCalled).isTrue();
    assertThat(solrRequest.getBasicAuthUser()).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"Bearer token", "Digest x", "Basic !!", "Basic", "", "Basic YTpi, Bearer x"})
  void refusesAnythingButBasicCredentials(String authorization) {
    for (String mode : new String[] {"basic", "basic-optional"}) {
      assertThat(call(mode, authorization).getStatus()).as(mode).isEqualTo(401);
      assertThat(toolCalled).as(mode).isFalse();
    }
  }

  @Test
  void failsWithoutACaller() {
    contextRunner
        .withPropertyValues("mcp.solr.auth-mode=basic-optional")
        .run(
            context -> {
              CallerAuthorization caller = context.getBean(CallerAuthorization.class);
              assertThatIllegalStateException().isThrownBy(() -> caller.applyTo(solrRequest));
            });
  }

  @Test
  void isOffWithoutAMode() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(CallerAuthorization.class));
  }

  @ParameterizedTest
  @CsvSource({
    "mcp.solr.auth-mode=bsic, bsic",
    "http.security.enabled=false, needs http.security.enabled=true"
  })
  void doesNotStartWithAnUnknownModeOrWithoutSecurity(String property, String reason) {
    contextRunner
        .withPropertyValues("mcp.solr.auth-mode=basic", property)
        .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(reason));
  }

  private MockHttpServletResponse call(String mode, @Nullable String authorization) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp");
    if (authorization != null) {
      request.addHeader("Authorization", authorization);
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    contextRunner
        .withPropertyValues("mcp.solr.auth-mode=" + mode)
        .run(
            context ->
                securityFilter(context)
                    .doFilter(
                        request,
                        response,
                        (toolRequest, toolResponse) -> {
                          toolCalled = true;
                          context.getBean(CallerAuthorization.class).applyTo(solrRequest);
                        }));
    return response;
  }

  private static FilterChainProxy securityFilter(ApplicationContext context) {
    return context.getBean(FilterChainProxy.class);
  }

  private static String basic(String credentials) {
    return "Basic "
        + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
  }
}
