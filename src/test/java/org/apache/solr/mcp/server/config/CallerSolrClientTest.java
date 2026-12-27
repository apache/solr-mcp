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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.List;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.request.QueryRequest;
import org.apache.solr.common.util.NamedList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class CallerSolrClientTest {

  private final RecordingClient solr = new RecordingClient();

  @Test
  void addsTheCallersCredentials() throws Exception {
    new CallerSolrClient(solr, request -> request.setBasicAuthCredentials("alice", "secret"))
        .request(new QueryRequest(), "books");

    assertThat(solr.users).containsExactly("alice");
  }

  @Test
  void neverCallsSolrWithoutACaller() {
    CallerSolrClient client =
        new CallerSolrClient(
            solr,
            request -> {
              throw new IllegalStateException("No caller");
            });
    QueryRequest ping = new QueryRequest();

    assertThatIllegalStateException().isThrownBy(() -> client.request(ping, "books"));
    assertThat(solr.users).isEmpty();
  }

  @Test
  void refusesASharedAccountNextToTheCallers() {
    StaticListableBeanFactory beans = new StaticListableBeanFactory();
    beans.addBean("caller", (CallerAuthorization) request -> {});
    ObjectProvider<CallerAuthorization> caller = beans.getBeanProvider(CallerAuthorization.class);
    SolrConfigurationProperties properties =
        new SolrConfigurationProperties("http://localhost:8983/solr/", "admin", "secret");
    JsonResponseParser parser = new JsonResponseParser(JsonMapper.shared());
    SolrConfig config = new SolrConfig();

    assertThatIllegalStateException()
        .isThrownBy(() -> config.solrClient(properties, parser, caller, "basic"))
        .withMessageContaining("set no Solr account");
  }

  @Test
  void neverFallsBackToTheSharedAccount() {
    ObjectProvider<CallerAuthorization> noCaller =
        new StaticListableBeanFactory().getBeanProvider(CallerAuthorization.class);
    SolrConfigurationProperties properties =
        new SolrConfigurationProperties("http://localhost:8983/solr/", "admin", "secret");
    JsonResponseParser parser = new JsonResponseParser(JsonMapper.shared());
    SolrConfig config = new SolrConfig();

    assertThatIllegalStateException()
        .isThrownBy(() -> config.solrClient(properties, parser, noCaller, "false"))
        .withMessageContaining("mcp.solr.auth-mode=false");
  }

  private static final class RecordingClient extends SolrClient {

    private final transient List<String> users = new ArrayList<>();

    @Override
    public NamedList<Object> request(SolrRequest<?> request, @Nullable String collection) {
      users.add(request.getBasicAuthUser());
      return new NamedList<>();
    }

    @Override
    public void close() {
      // Nothing to close.
    }
  }
}
