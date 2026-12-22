# HTTP Transport — Security Model

This document captures the security posture of the Solr MCP server when run in
**HTTP mode** (`PROFILES=http`). Companion to [`stdio.md`](./stdio.md), which
covers the default STDIO transport.

## TL;DR

HTTP mode is **secured by default**: the OAuth2 filter chain authenticates
every actuator endpoint except `/actuator/health`, and `@PreAuthorize` on every
MCP tool, resource, prompt and completion requires a token carrying
`solr:read`, `solr:write` or `solr:admin` (see
[Scoped authorization](#scoped-authorization)). Operators must configure an OAuth2 authorization server.
The MCP Authorization specification mandates this — STDIO is the only transport
that legitimately runs without auth.

## Trust model

| | STDIO | HTTP |
|---|---|---|
| Network listener | None | Servlet container on configured port |
| Trust boundary | OS user that launched the process | OAuth2 access token (JWT bearer) per request |
| Auth required | No (per [MCP Authorization spec](https://modelcontextprotocol.io/specification/2025-06-18/basic/authorization)) | Yes (per same spec) |
| Default in this codebase | Active | Active when `PROFILES=http` and `http.security.enabled=true` (default) |

## Configuration knobs

| Property | Env var | Default | Effect |
|---|---|---|---|
| `http.security.enabled` | `HTTP_SECURITY_ENABLED` | `true` | When `false`, the unsecured filter chain is active and every MCP/actuator endpoint is anonymous. Use only for local development. |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri` | `OAUTH2_ISSUER_URI` | *(empty)* | OpenID Provider issuer URL. Used to fetch JWKS for signature validation. Empty means "no OAuth2 wiring" — the filter chain still gates every non-`permitAll` endpoint with 401/403. Once set to a non-empty value it is resolved **eagerly at startup**, so the MCP server fails to start if that URL is unreachable. |
| `mcp.cors.allowed-origins` | `MCP_CORS_ALLOWED_ORIGINS` | `http://localhost:6274,http://127.0.0.1:6274` | Explicit CORS allowlist. Wildcards are rejected because the filter chain uses credentials. |
| `solr.url` | `SOLR_URL` | `http://localhost:8983/solr/` | Same as STDIO. |

## Security architecture

### 1. Filter chain (`HttpSecurityConfiguration`)

```java
http.authorizeHttpRequests(auth -> {
    auth.requestMatchers("/actuator/health").permitAll();
    auth.requestMatchers("/actuator", "/actuator/**").authenticated();
    auth.requestMatchers("/mcp").permitAll();   // gated by @PreAuthorize, see below
    auth.anyRequest().authenticated();
})
.with(McpServerOAuth2Configurer.mcpServerOAuth2(),
        cfg -> cfg.authorizationServer(issuerUrl)
                  .resourcePath("/mcp")
                  .validateAudienceClaim(true))
.cors(...).csrf(CsrfConfigurer::disable);
```

- `/mcp` is permitted at the HTTP layer because Spring AI MCP routes the entire
  JSON-RPC stream through one path. **Per-tool authorization is enforced via
  `@PreAuthorize(McpAuthorities.READ)` / `WRITE` / `ADMIN` on every MCP endpoint.** This
  replaces coarse authentication checks with fine-grained functional scopes.
- `/actuator/health` stays anonymous so load balancers and orchestrators can
  probe liveness. Everything else under `/actuator` requires auth so an
  unauthenticated caller cannot read the SBOM, read `/actuator/metrics` data
  that maps the tool surface, or change log levels.
- CSRF is disabled because the API is stateless Bearer-token: no cookies, no
  session, no auto-attached credentials by browsers. See [Spring Security —
  When to use CSRF protection](https://docs.spring.io/spring-security/reference/features/exploits/csrf.html#csrf-when).

### 2. JWT validation

The `mcpServerOAuth2()` configurer wires a Spring Security
`JwtDecoder` that validates:

1. **Signature** against the JWKS fetched from `issuer-uri`/`.well-known/openid-configuration`.
2. **Issuer** matches the configured `issuer-uri`.
3. **Expiration** (`exp`) and not-before (`nbf`).
4. **Audience** (`aud`) contains the server's canonical resource URI — per
   [RFC 8707 Resource Indicators](https://www.rfc-editor.org/rfc/rfc8707.html)
   and
   [the MCP Authorization spec's Token Audience Binding requirement](https://modelcontextprotocol.io/specification/2025-06-18/basic/authorization).

   That URI is **not a fixed string**. `McpServerOAuth2Configurer` builds it per
   request from the scheme, host and port the client used plus
   `resourcePath("/mcp")`. A client that calls `http://localhost:8080/mcp` needs a
   token with `aud` containing exactly `http://localhost:8080/mcp`; the same token
   sent to `http://127.0.0.1:8080/mcp` is rejected with
   `401 ... "The aud claim is not valid"`. Behind a reverse proxy or under a
   public hostname, the audience is the public URL. Read the value the server
   expects from the running instance rather than guessing:

   ```bash
   curl -s http://localhost:8080/.well-known/oauth-protected-resource/mcp | jq -r .resource
   # http://localhost:8080/mcp
   ```

Without audience validation, any valid JWT from the same IdP issued for any
sibling application would be accepted (CWE-345).

### 3. Per-IdP setup for the audience claim

The MCP server requires the JWT to carry an `aud` claim matching the canonical
resource URI. Per IdP:

| IdP | How to populate `aud` |
|---|---|
| **Auth0** | Create an API whose **Identifier** is the MCP server's resource URI (for a local trial `http://localhost:8080/mcp`), and pass `audience=<that identifier>` on the token request. Auth0 reflects it into `aud`. A different identifier such as `https://solr-mcp-api` yields tokens the server rejects. [Auth0 docs](https://auth0.com/docs/secure/tokens/access-tokens) · [step by step](./auth0.md). |
| **Okta** | Configure the audience on the Authorization Server (`Security → API → Authorization Servers → Settings`). Tokens issued from that AS will carry the configured `aud`. |
| **Keycloak** | Keycloak does **not** yet honor RFC 8707 `resource=` natively (see [Keycloak issue #41526](https://github.com/keycloak/keycloak/issues/41526)). Workaround: add an **Audience** protocol mapper on a client scope, set `Included Custom Audience` to the MCP server URL, and assign that client scope as a default scope on the MCP client. [Keycloak MCP integration docs](https://www.keycloak.org/securing-apps/mcp-authz-server) · [step by step](./keycloak.md). |

### 4. CORS

The CORS allowlist is intentionally narrow:

- **Origins**: explicit allowlist (default: the MCP Inspector's origins,
  `http://localhost:6274` and `http://127.0.0.1:6274`). Wildcards forbidden — combining `*` origin with
  credentials is the [classic CWE-942 misconfiguration](https://cwe.mitre.org/data/definitions/942.html).
- **Methods**: `GET, POST, DELETE, OPTIONS` — the methods used by the MCP
  Streamable HTTP transport.
- **Headers**: `Authorization, Content-Type, Mcp-Session-Id, MCP-Protocol-Version, Last-Event-ID`,
  plus `Mcp-Method, Mcp-Name`, the routing headers of the
  [2026-07-28 revision](../modern-protocol.md) (`MCP_PROTOCOL=modern`).
- **Credentials**: allowed (Bearer-token flows).

Add origins via `MCP_CORS_ALLOWED_ORIGINS` (comma-separated). Real production
MCP clients (Claude Desktop, Spring AI MCP client, etc.) speak HTTP from a
backend or native process and don't trigger CORS preflights — the allowlist
exists for browser-based tooling.

## Connecting an MCP client to a secured server

What a client observes, verified on 2026-09-16 against Keycloak 26.0 with the
audience mapper in place and against an Auth0 tenant with the API identifier
set to the resource URI (`curl`, the MCP Inspector CLI and Claude Code 2.1):

| Request | Without a token | With a valid token |
|---|---|---|
| `initialize`, `tools/list` on `/mcp` | `200` — `/mcp` is `permitAll` | `200` |
| `tools/call` on `/mcp` | `200` with `{"content":[{"type":"text","text":"Access Denied\nAccess Denied"}],"isError":true}` — `@PreAuthorize` denies inside the tool | tool result if the token carries the tool's scope ([Scoped authorization](#scoped-authorization)), otherwise `200` with `Access Denied` |
| `/actuator/metrics` (any actuator except `health`) | `401` + `WWW-Authenticate` | `200` |
| Anything, with an invalid or expired token | `401` + `WWW-Authenticate` naming the reason (`Jwt expired at …`, `The aud claim is not valid`, `Malformed token`) | — |

Two consequences for client setup:

1. **The server never answers an anonymous `/mcp` request with `401`, so MCP
   clients do not start an OAuth flow on their own.** Claude Code, the MCP
   Inspector and `mcp-remote` all document that they begin OAuth only when the
   server responds `401`/`403`. A client configured with just the URL therefore
   shows the server as *connected*, lists every tool, and gets `Access Denied`
   from every call — no browser opens, nothing looks broken. Give the client a
   token explicitly. Obtain one from your IdP first
   ([Keycloak](./keycloak.md#obtain-a-token) · [Auth0](./auth0.md#4-get-an-access-token)),
   then:

   | Client | Where the token goes |
   |---|---|
   | Claude Code | `claude mcp add --transport http solr-mcp http://localhost:8080/mcp --header "Authorization: Bearer $TOKEN"` |
   | MCP Inspector, CLI | `npx @modelcontextprotocol/inspector --cli http://localhost:8080/mcp --transport http --header "Authorization: Bearer $TOKEN" --method tools/call --tool-name list-collections` |
   | MCP Inspector, web UI | `npx @modelcontextprotocol/inspector --server-url http://localhost:8080/mcp --transport http --header "Authorization: Bearer $TOKEN"` |
   | Claude Desktop, JetBrains (via `mcp-remote`) | `"args": ["mcp-remote", "http://localhost:8080/mcp", "--header", "Authorization: Bearer ${TOKEN}"]` with `"env": {"TOKEN": "…"}` |
   | VS Code | `"headers": {"Authorization": "Bearer ${input:token}"}` on the `http` server entry |
   | Cursor | `"headers": {"Authorization": "Bearer ${env:TOKEN}"}` on the server entry |
   | Zed | `"headers": {"Authorization": "Bearer …"}` on the remote-server entry |

   Each per-client guide under [`docs/clients/`](../clients/) shows the full
   snippet.

2. **Tokens expire, and a static header does not refresh itself.** Keycloak's
   default access-token lifetime is 300 s; Auth0's is 86 400 s. When the token
   expires, tool calls fail with `401` and a client with a configured
   `Authorization` header reports the connection as failed rather than
   re-authenticating. For a trial, either raise the lifetime at the IdP
   (Keycloak: [one Admin API call](./keycloak.md#connecting-an-mcp-client)) or
   re-add the server with a fresh token. An application that calls this server
   should hold a `client_credentials` registration and refresh the token itself
   — [Configuring a Spring AI MCP Client](./keycloak.md#configuring-a-spring-ai-mcp-client)
   shows that pattern.

Interactive browser login (Claude Code `claude mcp login <name>`, the
Inspector's OAuth flow) additionally needs a client registered at the IdP with
the client's callback URL, and is not covered by these guides.

## Scoped authorization

Every MCP endpoint is gated by one of three independent, non-hierarchical scopes:

| Scope | Authority Checked | Intended Purpose & Coverage |
|---|---|---|
| `solr:read` | `SCOPE_solr:read` | All read-only operations: `search`, `list-collections`, `get-collection-stats`, `check-health`, `get-schema`, `list-fields`, `list-aliases`, `get-cluster-status`, `list-configsets`, MCP resources (`solr://collections`, `solr://{collection}/schema`, `solr://{collection}/fields`, `solr://cluster/status`), MCP prompts (`search-collection`, `explore-collections`, `setup-collection`, `index-data`, `view-schema`, `design-schema`), and completions. |
| `solr:write` | `SCOPE_solr:write` | Document indexing operations: `index-json-documents`, `index-csv-documents`, `index-xml-documents`, `index-markdown-documents`, and `index-url`. |
| `solr:admin` | `SCOPE_solr:admin` | Administrative and schema-altering actions: `create-collection`, `create-alias`, `delete-alias`, `add-fields`, and `add-field-types`. |

Tokens lacking the required scope are denied tool execution.

### Granting the scopes

1. In your IdP, create `solr:read`, `solr:write`, and `solr:admin`, and restrict who can receive `solr:write` and `solr:admin` to the users or service accounts that should hold them. Granting a scope to a *client* only controls what that client may ask for; if the IdP hands an optional scope to any user who requests it, any user can mint an admin token (in Keycloak, add role scope mappings — see [keycloak.md](keycloak.md#option-a-keycloak-client-scopes-recommended)). By default the server reads the standard `scope` claim, falling back to `scp`, each as a space-delimited string or a list, the same as Spring Security's `JwtGrantedAuthoritiesConverter`. For alternative claim mappings:
   - Keycloak realm roles (`realm_access.roles`), with the roles named exactly `solr:read`, `solr:write` and `solr:admin` (the shipped realm's `solr-writer` and `solr-admin` roles do not match): `OAUTH2_AUTHORITIES_CLAIM_EXPRESSION=[realm_access][roles]`
   - Auth0 RBAC (`permissions` array): `OAUTH2_AUTHORITIES_CLAIM_EXPRESSION=[permissions]`
2. **Compatibility bridge:** If your IdP cannot issue these scopes yet, grant all three to every valid token with configuration only. This turns per-token scope enforcement off — every authenticated caller can use every tool:

   ```properties
   spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions[0]={'solr:read','solr:write','solr:admin'}
   ```

   or in the environment:
   ```bash
   export OAUTH2_AUTHORITIES_CLAIM_EXPRESSION="{'solr:read','solr:write','solr:admin'}"
   ```

   > **Note:** In a properties file the `[0]` index is required so the configuration binder does not split the comma-separated list into separate expression strings. The `OAUTH2_AUTHORITIES_CLAIM_EXPRESSION` variable is bound at `[0]` for you.
3. Decode a token from the IdP to confirm the scopes are present, then remove the compatibility bridge.

## Operational guidance

### Required for production

1. **Set a real `OAUTH2_ISSUER_URI`** pointing at your authorization server.
   With the default (empty) value the filter chain answers `401`/`403` to
   everything except `/actuator/health` and `/mcp`, and every tool call on
   `/mcp` returns `Access Denied` because no token can be validated; with an unreachable value the server fails to start,
   because the JWT decoder resolves the issuer eagerly.
2. **Configure your IdP to populate `aud`** with the URL clients use to reach
   the server (see table above and §2).
3. **Bind to a private network or behind an authenticated ingress**. The MCP
   transport spec recommends localhost binding for local servers and
   authentication for everything else.

### Forbidden

- `mcp.cors.allowed-origins=*` together with `allowCredentials=true`.
- `http.security.enabled=false` on a network-reachable deployment.
- Passing `SOLR_URL` from MCP tool input — it must come from deployer-controlled
  environment.
- Setting `SOLR_INDEX_URL_ALLOWED_HOSTS=*` on a deployment whose network has
  internal services you would not expose to every authenticated MCP caller.
  `index-url` fetches any allow-listed host the server can reach; with `*` that
  includes loopback and RFC1918 services (link-local addresses and the addresses
  in `SOLR_INDEX_URL_BLOCKED_ADDRESSES`, by default the known AWS, Alibaba Cloud
  and Azure metadata addresses, stay refused; other providers' metadata endpoints
  are not enumerated, so add any your network exposes). Keep the default GitHub allow-list or
  add specific hosts.

## Primary sources

### MCP specification (2025-06-18)

- [MCP Authorization](https://modelcontextprotocol.io/specification/2025-06-18/basic/authorization) — OAuth2 resource server requirements, audience binding, token validation rules.
- [MCP Transports — Streamable HTTP security](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports#streamable-http) — Origin validation, localhost binding for local deployments, authentication requirements.
- [MCP Security Best Practices](https://modelcontextprotocol.io/specification/2025-06-18/basic/security_best_practices) — Confused deputy, token passthrough prohibition, SSRF, session hijacking.

### Spring AI / Spring AI Community

- [Spring AI MCP Security reference](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-security.html)
- [`spring-ai-community/mcp-security` README](https://github.com/spring-ai-community/mcp-security)
- [Sample: secured-tools `McpServerConfiguration`](https://github.com/spring-ai-community/mcp-security/blob/main/samples/sample-mcp-server-secured-tools/src/main/java/org/springaicommunity/mcp/security/sample/server/securedtools/McpServerConfiguration.java)
- [Spring Blog — *Securing Spring AI MCP servers with OAuth2* (2025-04-02)](https://spring.io/blog/2025/04/02/mcp-server-oauth2/)
- [Spring Blog — *Securing MCP Servers with Spring AI* (2025-09-30)](https://spring.io/blog/2025/09/30/spring-ai-mcp-server-security/)

### Spring Security / Spring Boot

- [Spring Security — OAuth2 Resource Server / JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
- [Spring Security — CSRF reference](https://docs.spring.io/spring-security/reference/features/exploits/csrf.html)
- [Spring Boot — Actuator Endpoints](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html)

### IdP-specific

- [Auth0 — Validate JSON Web Tokens](https://auth0.com/docs/secure/tokens/json-web-tokens/validate-json-web-tokens)
- [Keycloak — Integrating with Model Context Protocol](https://www.keycloak.org/securing-apps/mcp-authz-server)
- [Keycloak Issue #41526 — RFC 8707 resource parameter for MCP](https://github.com/keycloak/keycloak/issues/41526)

### Standards

- [RFC 7519 — JSON Web Token (JWT)](https://datatracker.ietf.org/doc/html/rfc7519)
- [RFC 6750 — OAuth 2.0 Bearer Token Usage](https://datatracker.ietf.org/doc/html/rfc6750)
- [RFC 8707 — Resource Indicators for OAuth 2.0](https://www.rfc-editor.org/rfc/rfc8707)
- [RFC 9728 — OAuth 2.0 Protected Resource Metadata](https://datatracker.ietf.org/doc/html/rfc9728)

### CWE / OWASP

- [CWE-306 (Missing Authentication for Critical Function)](https://cwe.mitre.org/data/definitions/306.html)
- [CWE-345 (Insufficient Verification of Data Authenticity)](https://cwe.mitre.org/data/definitions/345.html)
- [CWE-732 (Incorrect Permission Assignment)](https://cwe.mitre.org/data/definitions/732.html)
- [CWE-942 (Permissive Cross-domain Policy)](https://cwe.mitre.org/data/definitions/942.html)
- [CWE-943 (Query Logic Injection)](https://cwe.mitre.org/data/definitions/943.html)
- [OWASP API Security Top 10 (2023)](https://owasp.org/API-Security/editions/2023/en/0x00-header/)

## Related documents

- [Deployment model — single-tenant by design](./deployment-model.md)
- [STDIO transport security model](./stdio.md)
- OAuth2 provider setup: [Auth0](./auth0.md) · [Keycloak](./keycloak.md)
- [GraalVM native image spec](../../dev-docs/graalvm-native-image.md)
- [Logging architecture](../../dev-docs/logging.md)
