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
import jakarta.servlet.ServletException;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

/**
 * The startup class start.spring.io generates for WAR packaging. Nothing names it: the servlet
 * container has to scan the WAR to find it.
 */
public class ServletInitializer extends SpringBootServletInitializer {

  /** Called by the servlet container. */
  public ServletInitializer() {
    // Declared only to carry the Javadoc above; javadoc warns on an implicit constructor.
  }

  @Override
  public void onStartup(ServletContext servletContext) throws ServletException {
    // The default profile is stdio, which has no web server.
    servletContext.setInitParameter("spring.profiles.active", "http");
    super.onStartup(servletContext);
  }

  @Override
  protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
    return application.sources(Main.class);
  }
}
