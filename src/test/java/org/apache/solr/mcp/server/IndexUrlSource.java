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

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A small CSV document on a loopback HTTP server, for the tests that call every tool and so need a
 * URL {@code index-url} can fetch. The server starts when the class is first used and stops with
 * the test JVM: the JDK server's dispatcher answers on its own thread, and the tests share it.
 */
final class IndexUrlSource {

  private static final String HOST = "127.0.0.1";
  private static final String PATH = "/contract.csv";
  private static final byte[] DOCUMENT =
      "id,title\ncontract-url-1,Contract URL\n".getBytes(StandardCharsets.UTF_8);
  private static final HttpServer SERVER = start();

  private IndexUrlSource() {}

  static String documentUrl() {
    return "http://" + HOST + ":" + SERVER.getAddress().getPort() + PATH;
  }

  /** Puts the server's host on the allow-list of the application under test. */
  static void allowIn(DynamicPropertyRegistry registry) {
    registry.add("solr.index-url.allowed-hosts", () -> HOST);
  }

  private static HttpServer start() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress(HOST, 0), 0);
      server.createContext(
          PATH,
          exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/csv");
            exchange.sendResponseHeaders(200, DOCUMENT.length);
            try (var body = exchange.getResponseBody()) {
              body.write(DOCUMENT);
            }
          });
      server.start();
      Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
