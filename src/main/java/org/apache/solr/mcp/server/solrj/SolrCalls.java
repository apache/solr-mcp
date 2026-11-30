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
package org.apache.solr.mcp.server.solrj;

import java.io.IOException;
import org.apache.solr.client.solrj.SolrServerException;

/** Types for making calls to Solr through SolrJ. */
public final class SolrCalls {

  private SolrCalls() {
    // Utility class — prevent instantiation
  }

  /**
   * A call to Solr, which may fail with SolrJ's checked exceptions. Neither {@link
   * java.util.function.Supplier}, which cannot throw them, nor {@link
   * java.util.concurrent.Callable}, which widens them to {@link Exception}, fits.
   *
   * @param <T> what the call returns
   */
  @FunctionalInterface
  public interface SolrCall<T> {

    /**
     * Makes the call.
     *
     * @return the call's result
     * @throws SolrServerException if SolrJ could not complete the request
     * @throws IOException if the request failed on the wire
     */
    T call() throws SolrServerException, IOException;
  }
}
