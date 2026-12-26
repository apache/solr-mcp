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
package org.apache.solr.mcp.server;

import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.logging.LoggingApplicationListener;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Starts the server when it runs as a WAR inside Solr's Jetty.
 *
 * <p>{@code WEB-INF/web.xml} names this listener, so the container needs no annotation scanning.
 * Solr's Jetty has none, and Spring Boot's usual WAR startup depends on it.
 */
public class SolrWebappListener extends SpringBootServletInitializer
    implements ServletContextListener {

  private @Nullable ConfigurableApplicationContext applicationContext;

  /** Called by the servlet container. */
  public SolrWebappListener() {
    // Declared only to carry the Javadoc above; javadoc warns on an implicit constructor.
  }

  @Override
  public void contextInitialized(ServletContextEvent event) {
    ServletContext servletContext = event.getServletContext();
    // Solr owns the JVM, so logging stops with the webapp and not in a JVM shutdown hook.
    servletContext.setAttribute(LoggingApplicationListener.REGISTER_SHUTDOWN_HOOK_PROPERTY, false);
    // A context parameter outranks the environment, so PROFILES=stdio cannot select STDIO here.
    servletContext.setInitParameter("spring.profiles.active", "http");
    applicationContext =
        (ConfigurableApplicationContext) createRootApplicationContext(servletContext);
  }

  @Override
  public void contextDestroyed(ServletContextEvent event) {
    if (applicationContext != null) {
      applicationContext.close();
    }
  }

  @Override
  protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
    return builder.sources(Main.class);
  }
}
