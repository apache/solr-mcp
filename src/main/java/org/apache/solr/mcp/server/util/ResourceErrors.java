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
package org.apache.solr.mcp.server.util;

import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;

/**
 * Builds the JSON-RPC errors a failed resource read reports, with the codes the MCP revision the
 * server speaks asks for.
 *
 * <p>A resource method throws one of these {@link McpError}s; on 2026-07-28 Spring AI passes it to
 * the client unchanged, where any other exception would become a bare {@code -32603 Internal
 * error}. On the 2025 revisions Spring AI 2.1.0 still wraps it: its callback tests the reflective
 * call's {@code InvocationTargetException}, not the cause, for an {@code McpError}, so the client
 * gets {@code -32602} with {@code "Error invoking resource method ... in <class>"} in front of this
 * error's message. The codes below take effect there once Spring AI unwraps the cause.
 *
 * <ul>
 *   <li><b>Not found.</b> 2025-11-25 lists {@code -32002}; 2026-07-28 requires {@code -32602}
 *       (SEP-2164). Both carry the requested URI as {@code data.uri}. The code therefore depends on
 *       the revision, which {@code McpResourceErrorsConfiguration} picks the same way the transport
 *       is picked, so a native image cannot disagree with its own transport.
 *   <li><b>Any other failure.</b> {@code -32603} on every revision.
 * </ul>
 */
public final class ResourceErrors {

  private final int notFoundCode;

  private ResourceErrors(int notFoundCode) {
    this.notFoundCode = notFoundCode;
  }

  /**
   * The errors of the 2025 revisions, which report a missing resource as {@code -32002}.
   *
   * @return errors for the {@code streamable} and {@code stateless} protocols
   */
  public static ResourceErrors forLegacyRevisions() {
    return new ResourceErrors(McpSchema.ErrorCodes.RESOURCE_NOT_FOUND);
  }

  /**
   * The errors of the 2026-07-28 revision, which reports a missing resource as {@code -32602}.
   *
   * @return errors for the {@code modern} protocol
   */
  public static ResourceErrors forModernRevision() {
    return new ResourceErrors(io.modelcontextprotocol.modern.McpSchema.ErrorCodes.INVALID_PARAMS);
  }

  /**
   * The error for a resource that does not exist.
   *
   * @param uri the URI that was read
   * @param message what was not found, free of Solr internals
   * @return the error to throw from the resource method
   */
  public McpError notFound(String uri, String message) {
    return McpError.builder(notFoundCode).message(message).data(Map.of("uri", uri)).build();
  }

  /**
   * The error for a resource that could not be read for any other reason.
   *
   * @param message the fixed text the client sees, free of Solr internals
   * @return the error to throw from the resource method
   */
  public static McpError internalError(String message) {
    return McpError.builder(McpSchema.ErrorCodes.INTERNAL_ERROR).message(message).build();
  }
}
