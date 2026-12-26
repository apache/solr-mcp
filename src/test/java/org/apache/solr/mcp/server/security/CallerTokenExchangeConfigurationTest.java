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

import org.apache.solr.mcp.server.config.CallerAuthorization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@DisabledInNativeImage // ApplicationContextRunner needs runtime proxies.
class CallerTokenExchangeConfigurationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withInitializer(
              context -> {
                context.getEnvironment().addActiveProfile("http");
                // SpringApplication sets this too. It converts the mode.
                context.getBeanFactory().setConversionService(new ApplicationConversionService());
              })
          .withUserConfiguration(CallerTokenExchangeConfiguration.class);

  @Test
  void isOffWithoutAMode() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(CallerAuthorization.class));
  }

  @ParameterizedTest
  @CsvSource({
    "mcp.solr.auth-mode=tokenexchnge, tokenexchnge",
    "http.security.enabled=false, needs http.security.enabled=true"
  })
  void doesNotStartWithAnUnknownModeOrWithoutSecurity(String property, String reason) {
    contextRunner
        .withPropertyValues("mcp.solr.auth-mode=token-exchange", property)
        .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(reason));
  }
}
