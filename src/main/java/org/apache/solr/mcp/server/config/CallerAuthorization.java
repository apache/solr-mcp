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

import org.apache.solr.client.solrj.SolrRequest;

/** Adds the credentials of the current caller to a request for Solr. */
@FunctionalInterface
public interface CallerAuthorization {

  /**
   * Adds the caller's credentials, or none if the caller may call Solr anonymously.
   *
   * @param request the request about to be sent to Solr
   * @throws IllegalStateException if the current thread serves no caller
   */
  void applyTo(SolrRequest<?> request);
}
