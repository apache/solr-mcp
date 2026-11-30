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
package org.apache.solr.mcp.server.modern;

import java.util.List;
import java.util.Map;
import org.apache.solr.mcp.server.McpContractConformanceTestBase;
import org.apache.solr.mcp.server.McpToolFailures;
import org.apache.solr.mcp.server.TestcontainersConfiguration;
import org.apache.solr.mcp.server.util.SolrCalls;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The contract conformance checks over the modern (2026-07-28) protocol, as raw JSON-RPC. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "http.security.enabled=false",
      "spring.docker.compose.enabled=false",
      "MCP_PROTOCOL=modern",
      // Its own context, not McpModernProtocolHttpIntegrationTest's: Spring pauses a cached
      // context between test classes, and the modern HTTP transport answers 503 "Server is
      // shutting down" to the class that resumes it.
      "solr.mcp.test.context=modern-contract-conformance"
    })
@ActiveProfiles("http")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(TestcontainersConfiguration.class)
@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class McpModernContractConformanceIntegrationTest extends McpContractConformanceTestBase {

  @LocalServerPort private int port;

  private final ModernMcpToolClient tools = new ModernMcpToolClient(() -> port);

  @Override
  protected List<Map<String, Object>> listTools() throws Exception {
    return tools.listTools();
  }

  @Override
  protected Map<String, Object> callTool(String name, Map<String, Object> arguments)
      throws Exception {
    return tools.callTool(name, arguments);
  }

  @Override
  protected Map<String, Object> readResourceError(String uri) throws Exception {
    return tools.readResourceError(uri);
  }

  /** 2026-07-28: {@code -32602} with the URI as {@code data.uri}, and no internals. */
  @Override
  protected void assertResourceNotFound(String uri, Map<String, Object> error) {
    McpToolFailures.assertResourceError(
        uri,
        error,
        io.modelcontextprotocol.modern.McpSchema.ErrorCodes.INVALID_PARAMS,
        SolrCalls.LIST_COLLECTIONS_HINT,
        true);
  }
}
