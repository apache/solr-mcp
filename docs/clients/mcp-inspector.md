# MCP Inspector

The [MCP Inspector](https://github.com/modelcontextprotocol/inspector) is a web-based tool for testing and debugging MCP servers. It lets you browse available tools, invoke them interactively, and inspect responses.

These steps are for Inspector v2 (checked against v2.9.0, and the bearer-token steps against v2.17.0). The older 0.x releases have a different layout.

### Install ###

```bash
npx @modelcontextprotocol/inspector
```

This starts the Inspector UI at `http://localhost:6274` and opens it in your browser. The terminal prints the URL with its session token (`?MCP_INSPECTOR_API_TOKEN=…`); open that URL if no browser window appears.

Servers are added from the **Servers** page with **Add Servers → + Add manually**, and saved to `~/.mcp-inspector/mcp.json`. Connect a server with the toggle on its card; the **Tools**, **Prompts** and **Resources** tabs then work against it.

***

## STDIO Mode ##

1. **Add Servers → + Add manually**
2. **Server ID**: `solr-mcp-stdio`
3. **Transport**: `stdio (local process)`
4. **Command**: `java`
5. **Arguments** (one per line):

        -jar
        /absolute/path/to/solr-mcp-1.0.0-SNAPSHOT.jar

6. **Environment**: `SOLR_URL=http://localhost:8983/solr/`
7. Click **Add**, then switch the server's toggle on

The Inspector runs `java` from the `PATH` of the shell you started it in, and the server needs Java 21 or later. If that `java` is older, the card shows **Failed** and the console on the right shows an `UnsupportedClassVersionError`; put the full path to a newer `java` in **Command**.

Once connected, the protocol log on the right shows the `initialize`, `tools/list`, `prompts/list` and `resources/list` exchange:

![MCP Inspector connected to the server over STDIO](../../images/mcp-inspector-stdio.png)

***

## HTTP Mode ##

1. Start the server in HTTP mode:

        # JAR
        PROFILES=http java -jar build/libs/solr-mcp-1.0.0-SNAPSHOT.jar

        # Or Gradle
        PROFILES=http ./gradlew bootRun

        # Or Docker (local image — build first with ./gradlew jibDockerBuild)
        docker run -p 8080:8080 --rm \
            -e PROFILES=http \
            -e OTEL_TRACES_URL=http://host.docker.internal:4318/v1/traces \
            -e OTEL_METRICS_URL=http://host.docker.internal:4318/v1/metrics \
            -e OTEL_LOGS_URL=http://host.docker.internal:4318/v1/logs \
            -e SOLR_URL=http://host.docker.internal:8983/solr/ \
            solr-mcp:latest

    The HTTP transport is secured by default: without a bearer token the client still connects and lists the tools, but every tool call returns `Access Denied`. The server never answers `/mcp` with `401`, so no OAuth login starts. For a local experiment on your own machine only, add `HTTP_SECURITY_ENABLED=false` to the server's environment; see the [HTTP security model](../security/http.md) before exposing it to anyone else.

2. **Add Servers → + Add manually**
3. **Server ID**: `solr-mcp-http`
4. **Transport**: `streamable-http`
5. **URL**: `http://localhost:8080/mcp`
6. Click **Add**, then switch the server's toggle on

**Linux users** (Docker option): add `--add-host=host.docker.internal:host-gateway` to the `docker run` command.

Without a token the Inspector still connects and lists the tools; calling them needs a bearer token (next section).

![MCP Inspector connected to the server over Streamable HTTP](../../images/mcp-inspector-http.png)

***

## Secured HTTP (bearer token) ##

The Inspector starts its OAuth flow only when the server answers `401`. This server never does that on `/mcp` — the handshake is anonymous and `@PreAuthorize` denies inside each tool — so with the URL alone the Inspector connects, lists every tool, and every call returns `Access Denied`. Pass a token from your identity provider with `--header` instead. It applies to the ad-hoc server the Inspector opens with:

```bash
# Web UI
npx @modelcontextprotocol/inspector --server-url http://localhost:8080/mcp --transport http \
    --header "Authorization: Bearer $TOKEN"

# CLI: one tool call, no browser
npx @modelcontextprotocol/inspector --cli http://localhost:8080/mcp --transport http \
    --header "Authorization: Bearer $TOKEN" --method tools/call --tool-name list-collections
```

The token's `aud` claim must contain the exact URL given here (`http://localhost:8080/mcp`), and when it expires calls fail with `401` until you relaunch with a fresh one.

In the Inspector UI instead of the command line:

1. Get an access token from your provider. With the Keycloak realm that `compose.yaml` imports (start it with `docker compose --profile http up -d keycloak`, and run the server with `OAUTH2_ISSUER_URI=http://localhost:8180/realms/solr-mcp`):

        curl -s -X POST http://localhost:8180/realms/solr-mcp/protocol/openid-connect/token \
          -d grant_type=client_credentials \
          -d client_id=solr-mcp-service \
          -d client_secret=dev-only-not-a-secret \
          --data-urlencode "scope=solr:write solr:admin" | jq -r .access_token

    Without the `scope` parameter the token carries only `solr:read`, which covers the read tools, every resource, prompt and completion; the indexing tools need `solr:write` and the admin tools `solr:admin`. The `solr-mcp-service` service account holds both roles, so Keycloak grants both.

2. On the server's card, open **Settings → Custom Headers → + Add Header**
3. Set the key to `Authorization` and the value to `Bearer <token>`
4. Close the dialog and click **Reconnect now** on the notice that appears (or switch the server's toggle off and on); headers take effect on the next connect

The token's audience must match the URL the Inspector connects to, so use `http://localhost:8080/mcp` rather than `127.0.0.1` with the Keycloak realm above.

![MCP Inspector custom Authorization header](../../images/mcp-inspector-http-oauth-headers.png)

With a valid token, calls to the tools its scopes cover succeed — here `check-health` on `films`, which needs `solr:read`. A tool whose scope the token lacks returns `Access Denied`, the same as a call without a token:

![MCP Inspector check-health succeeding with a bearer token](../../images/mcp-inspector-http-oauth-success.png)

Without one, every tool call returns `Access Denied`:

![MCP Inspector search denied without a bearer token](../../images/mcp-inspector-http-oauth-failure.png)

See the [HTTP security model](../security/http.md) for server-side OAuth2 setup with [Auth0](../security/auth0.md) and [Keycloak](../security/keycloak.md).

***

## Resources, prompts and completions ##

The **Resources** tab lists `solr://collections` and `solr://cluster/status`, and the `solr://{collection}/schema` and `solr://{collection}/fields` templates:

![MCP Inspector reading the solr://collections resource](../../images/mcp-inspector-list-resources.png)

Typing into the template's `collection` field asks the server for completions, which come back as live collection names:

![MCP Inspector completing the collection argument](../../images/mcp-inspector-resource-completion.png)

The **Prompts** tab lists the server's six workflow prompts. The `collection` argument of `search-collection` (shown here), `index-data`, `view-schema` and `design-schema` completes the same way:

![MCP Inspector completing a prompt's collection argument](../../images/mcp-inspector-prompt-completion.png)
