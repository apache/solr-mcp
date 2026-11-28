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

import static org.junit.jupiter.api.Assertions.*;

import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.task.SimpleAsyncTaskExecutorBuilder;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import tools.jackson.databind.json.JsonMapper;

@JsonTest
class SolrConfigUrlNormalizationTest {

  @Autowired private JsonMapper jsonMapper;

  @ParameterizedTest
  @CsvSource({
    "http://localhost:8983, http://localhost:8983/solr",
    "http://localhost:8983/, http://localhost:8983/solr",
    "http://localhost:8983/solr, http://localhost:8983/solr",
    "http://localhost:8983/solr/, http://localhost:8983/solr",
    "http://localhost:8983/custom/solr/, http://localhost:8983/custom/solr"
  })
  void testUrlNormalization(String inputUrl, String expectedUrl) throws Exception {
    SolrConfigurationProperties testProperties =
        new SolrConfigurationProperties(inputUrl, null, null);
    SolrConfig solrConfig = new SolrConfig();

    try (SimpleAsyncTaskExecutor executor =
            solrConfig.solrClientExecutor(new SimpleAsyncTaskExecutorBuilder());
        SolrClient client =
            solrConfig.solrClient(
                testProperties,
                new JsonResponseParser(jsonMapper),
                solrConfig.solrRequestWriter(),
                executor)) {
      assertNotNull(client);

      var httpClient = assertInstanceOf(HttpJdkSolrClient.class, client);
      assertEquals(expectedUrl, httpClient.getBaseURL());
    }
  }
}
