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
package org.apache.solr.mcp.server.config;

import org.apache.solr.mcp.server.util.ResourceErrors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.NoneNestedConditions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * Picks the {@link ResourceErrors} of the MCP revision the server speaks.
 *
 * <p>The choice uses the same {@code spring.ai.mcp.server.protocol} condition as the transport, not
 * a runtime property read, so Spring AOT fixes both at build time and a native image always reports
 * the not-found code of the transport it was built with.
 */
@Configuration(proxyBeanMethods = false)
class McpResourceErrorsConfiguration {

  private static final String PROTOCOL = "spring.ai.mcp.server.protocol";

  private static final String MODERN = "modern";

  @Bean
  @ConditionalOnProperty(name = PROTOCOL, havingValue = MODERN)
  ResourceErrors modernResourceErrors() {
    return ResourceErrors.forModernRevision();
  }

  @Bean
  @Conditional(NotModernProtocol.class)
  ResourceErrors legacyResourceErrors() {
    return ResourceErrors.forLegacyRevisions();
  }

  /** Matches unless {@code spring.ai.mcp.server.protocol} is {@code modern}. */
  static final class NotModernProtocol extends NoneNestedConditions {

    NotModernProtocol() {
      super(ConfigurationPhase.REGISTER_BEAN);
    }

    @ConditionalOnProperty(name = PROTOCOL, havingValue = MODERN)
    static final class ModernProtocol {}
  }
}
