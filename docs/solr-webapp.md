# Running inside Solr (WAR with Jetty's annotation scanner)

> **Prototype, for comparison.** This is one of two approaches under discussion in
> [#346](https://github.com/apache/solr-mcp/issues/346). The other one is
> [#359](https://github.com/apache/solr-mcp/pull/359), which needs no extra jars in Solr.

The server runs as a web application inside Solr's own Jetty, at `/solr-mcp` next to `/solr`. Spring is
started by a `ServletInitializer`, the class start.spring.io generates for WAR packaging. Jetty has to
scan the WAR to find that class, and Solr's Jetty does not include the scanner, so six jars are added to
Solr's `server/lib`. The comments on `solrJettyJars` in `build.gradle.kts` say why each one is needed.

It needs Java 21 or later, and Solr 10.0 or 10.1. The Jetty jars must have the version of Solr's Jetty,
12.0.34 in both.

## Build

```bash
./gradlew solrWar solrJettyJars
```

This creates `build/libs/solr-mcp-<version>.war` and the six jars in `build/solr-jetty-jars`.

## Try it with Docker

Run this from the root of the repository:

```bash
docker run --rm --name solr-mcp-war -p 127.0.0.1:8983:8983 -e HTTP_SECURITY_ENABLED=false \
  -v "$PWD/build/libs/solr-mcp-1.0.0-SNAPSHOT.war:/opt/solr/server/solr-mcp/solr-mcp.war:ro" \
  -v "$PWD/src/war/jetty/modules/mcp.mod:/opt/solr/server/modules/mcp.mod:ro" \
  -v "$PWD/src/war/jetty/etc/jetty-mcp.xml:/opt/solr/server/etc/jetty-mcp.xml:ro" \
  -v "$PWD/build/solr-jetty-jars/jetty-ee10-annotations-12.0.34.jar:/opt/solr/server/lib/jetty-ee10-annotations-12.0.34.jar:ro" \
  -v "$PWD/build/solr-jetty-jars/jetty-ee10-plus-12.0.34.jar:/opt/solr/server/lib/jetty-ee10-plus-12.0.34.jar:ro" \
  -v "$PWD/build/solr-jetty-jars/jetty-plus-12.0.34.jar:/opt/solr/server/lib/jetty-plus-12.0.34.jar:ro" \
  -v "$PWD/build/solr-jetty-jars/jetty-jndi-12.0.34.jar:/opt/solr/server/lib/jetty-jndi-12.0.34.jar:ro" \
  -v "$PWD/build/solr-jetty-jars/asm-9.10.1.jar:/opt/solr/server/lib/asm-9.10.1.jar:ro" \
  -v "$PWD/build/solr-jetty-jars/jakarta.annotation-api-3.0.0.jar:/opt/solr/server/lib/jakarta.annotation-api-3.0.0.jar:ro" \
  solr:10.1.0 solr-foreground --jettyconfig "--module=mcp"
```

This one container runs both Solr and the MCP server, in the same JVM. Check it with:

```bash
curl http://localhost:8983/solr-mcp/actuator/health
```

`HTTP_SECURITY_ENABLED=false` turns off every MCP access check, so use it only for a trial on your own
machine. Solr's own login does not protect `/solr-mcp`.

The settings, security and client setup are the same as in the
[guide of #359](https://github.com/adityamparikh/solr-mcp/blob/prototype/solr-war/docs/solr-webapp.md#settings).
