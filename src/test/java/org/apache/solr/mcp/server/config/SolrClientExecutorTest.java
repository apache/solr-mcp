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

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import tools.jackson.databind.json.JsonMapper;

/**
 * The executor {@link SolrConfig} gives the Solr client: Spring Boot's builder, daemon threads so a
 * STDIO server exits when the client closes stdin, and Boot's own task executor left in place.
 */
@DisabledInNativeImage // ApplicationContextRunner relies on JDK proxies
class SolrClientExecutorTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(UserConfigurations.of(SolrConfig.class))
          .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class))
          .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
          .withPropertyValues("solr.url=http://localhost:8983/solr/");

  @Test
  void solrClientThreadsAreDaemonPlatformThreadsWithoutVirtualThreads() {
    contextRunner.run(
        context -> {
          Thread thread = threadOf(solrClientExecutor(context));
          assertThat(thread.isDaemon())
              .as("a non-daemon thread keeps a STDIO server alive after EOF")
              .isTrue();
          assertThat(thread.isVirtual()).isFalse();
          assertThat(thread.getName()).startsWith("solr-client-");
        });
  }

  @Test
  void solrClientThreadsAreVirtualWhenVirtualThreadsAreEnabled() {
    contextRunner
        .withPropertyValues("spring.threads.virtual.enabled=true")
        .run(
            context -> {
              Thread thread = threadOf(solrClientExecutor(context));
              assertThat(thread.isVirtual()).isTrue();
              assertThat(thread.isDaemon()).isTrue();
            });
  }

  @Test
  void bootStillAutoConfiguresTheApplicationTaskExecutor() {
    contextRunner.run(
        context ->
            assertThat(context)
                .hasBean(TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME));
  }

  @Test
  void contextClosesTheExecutor() {
    AtomicReference<SimpleAsyncTaskExecutor> executor = new AtomicReference<>();
    contextRunner.run(context -> executor.set(solrClientExecutor(context)));
    assertThat(executor.get().isActive()).as("closing the context closes the executor").isFalse();
  }

  private static SimpleAsyncTaskExecutor solrClientExecutor(ApplicationContext context) {
    return context.getBean(SolrConfig.SOLR_CLIENT_EXECUTOR, SimpleAsyncTaskExecutor.class);
  }

  private static Thread threadOf(SimpleAsyncTaskExecutor executor) throws Exception {
    return executor.submit(Thread::currentThread).get(10, TimeUnit.SECONDS);
  }
}
