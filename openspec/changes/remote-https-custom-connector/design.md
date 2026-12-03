# Design

## Context

See proposal.md for motivation. The facts that shape the approach:

- **HTTP security wiring.** `HttpSecurityConfiguration` builds the secured filter chain.
  It permits `/actuator/health`, requires authentication for the rest of `/actuator/**`,
  and permits `/mcp`, relying on `@PreAuthorize` on each `@McpTool` (the
  `mcp-server-security` "secured tools" pattern). It applies
  `McpServerOAuth2Configurer` only when an issuer URI is set.
- **What `mcp-server-security` 0.1.14 already does.** The configurer installs
  `BearerResourceMetadataTokenAuthenticationEntryPoint`, which adds
  `resource_metadata="<origin>/.well-known/oauth-protected-resource/mcp"` to the
  `WWW-Authenticate` header. It also serves that metadata document. The entry point
  only runs for a request that reaches an `authenticated()` rule without credentials,
  and `/mcp` never does today.
- **Origin is computed per request.** The entry point, the metadata `resource`, and
  `AudienceValidationJwtDecoder` (through `ResourceIdentifier.getResource()`) all build
  their URL from `UrlUtils.buildFullRequestUrl(request)`. That uses the request's
  scheme, host, and port. `ResourceIdentifier` is a `final` class with no setting for a
  fixed public URL.
- **Proxy headers are ignored by default.** Spring Boot 4.2 defaults
  `server.forward-headers-strategy` to `NONE` unless it detects a cloud platform, and
  `application-http.properties` does not set it.
- **Two protocol revisions, one endpoint.** Upstream `main` runs Boot 4.2.0, Spring AI
  2.1.0 and Spring Security 7.2.0. `spring.ai.mcp.server.protocol=${MCP_PROTOCOL:stateless}`
  selects one of two protocols for a deployment:
  - `stateless` (the default): streamable HTTP on the 2025 revisions.
  - `modern`: the 2026-07-28 revision, with no `initialize`, `server/discover`, `_meta`
    on every request, and `Mcp-Method`/`Mcp-Name` headers.

  Both are served on `POST /mcp` behind the same security filter chain. Native images fix
  the protocol at build time.
- **Claude's side, from the connector docs.** Claude calls from `160.79.104.0/21`. It
  needs `401` plus `WWW-Authenticate: Bearer resource_metadata=...`, and ignores that
  header on a `200`. The metadata `resource` must equal the connector URL exactly. The
  authorization server must offer DCR or CIMD, accept S256 PKCE, register the callback
  `https://claude.ai/api/mcp/auth_callback`, and answer within 10 s.

## Goals / Non-Goals

**Goals:**
- A stock solr-mcp image, given an issuer URI and a public HTTPS URL, works as a Claude
  custom connector with no code or image changes by the operator.
- The same behavior on the Jib JVM image and the native-http image.

**Non-Goals:**
- Changing `@PreAuthorize`/scope semantics (PR #284 owns those).
- Origin/Host allowlist filtering of MCP requests (the configurer's
  `allowedOrigins`/`allowedHosts`). Claude calls server-to-server, and CORS stays as is.
- Shipping or operating a hosted instance.

## Decisions

### D1. Challenge at the filter chain: `/mcp` becomes `authenticated()`

The secured chain changes `/mcp` from `permitAll()` to `authenticated()`. An
unauthenticated request then falls through to the library's entry point and gets the
`401` + `resource_metadata` challenge. The tool-level `@PreAuthorize` stays as the
authorization layer (scopes), while the filter chain becomes the authentication layer.

This returns solr-mcp to the library's default. The `mcp-security` README's quick start
secures every endpoint, and lists "only secure tool calls" (`/mcp` `permitAll` plus
method security) as a special case. solr-mcp has used that special case until now.

The rule applies whether or not an issuer is configured. With no issuer, the server
cannot validate any token, so a plain rejection with no metadata link is more honest
than today's `200` + `Access Denied`. With no bearer entry point, Spring Security
falls back to `Http403ForbiddenEntryPoint`, so the status is `403`. That matches what
`HttpSecurityFilterChainTest` already asserts for the actuator paths in that
configuration. It also matches how the chain already treats every
other non-public endpoint.

*Alternatives considered:*
- *Keep `permitAll` and signal from the tool layer.* JSON-RPC errors travel in a
  `200`, and Claude ignores a challenge on a `200`. Rejected.
- *Challenge only `tools/call` and leave `initialize`/`tools/list` anonymous.* This
  needs a body-inspecting request matcher. Claude starts OAuth on the first
  challenged request anyway, so anonymous discovery gains nothing for this client.
  Rejected as complexity without a consumer.

### D2. Public origin from forwarded headers, using `NATIVE`

Set `server.forward-headers-strategy=native` in `application-http.properties`. On
Tomcat this installs `RemoteIpValve`, which rewrites the request's scheme, host, and
port from `X-Forwarded-Proto`/`X-Forwarded-Host`/`X-Forwarded-Port`. Every URL in D1's
challenge, the metadata document, and audience validation then uses the public
`https://` origin with no library changes.

`NATIVE` over `FRAMEWORK`: `RemoteIpValve` honors the headers only from addresses that
match `server.tomcat.remoteip.internal-proxies`. Boot's default list covers loopback and
private ranges. Spring's `ForwardedHeaderFilter` (`FRAMEWORK`) trusts any sender, so a
client could forge `X-Forwarded-Host` and steer the metadata link or the expected
audience. Operators whose proxy has a public address set
`SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`.

The library has already met this case. In spring-ai-community/mcp-security#79, a server
behind nginx TLS reported `resource: http://...` and the client rejected it with
"Protected resource http://… does not match expected https://…". The resolution was to
set Tomcat's `remoteip.protocol-header` and have nginx send `X-Forwarded-Proto`. That is
the same approach as here.

*Alternative considered:* add a `mcp.public-url` property and feed it to the metadata
customizer. The entry point and the audience decoder still read the request through the
`final` `ResourceIdentifier`, so a fixed URL would need a fork or an upstream change in
`mcp-server-security`. Worth raising upstream, but it is not needed here.

### D3. TLS: proxy by default, built-in TLS as an option

Ending TLS at an ingress or load balancer is the documented default, and D2 makes it
work. For single-container deployments, Boot's SSL bundles turn on HTTPS with
environment variables alone:
`SPRING_SSL_BUNDLE_PEM_WEBSERVER_KEYSTORE_CERTIFICATE`, `..._PRIVATE_KEY`,
`SERVER_SSL_BUNDLE=webserver`, and optionally `..._RELOAD_ON_UPDATE=true` for
cert-manager or Certbot rotation. No SSL properties are added to
`application-http.properties`, because a bundle bound to empty placeholders would fail
at startup for everyone who does not use it.

*Alternative considered:* bake a self-signed certificate into the image. Claude
requires a publicly trusted certificate, so this only helps local testing, which
tunnels (Cloudflare Tunnel, ngrok) already cover. Rejected.

### D4. IdP setup is documentation, not code

Client registration, the callback URL, PKCE, and audience are authorization-server
settings. The guides gain a "Claude connector" section per IdP.

Client registration leads with **CIMD** (client ID metadata documents) wherever the IdP
supports it. The 2026-07-28 revision deprecates DCR in favor of CIMD, and Claude supports
both. DCR stays as the documented fallback.
- **Keycloak:** CIMD if the deployed Keycloak version supports it. Otherwise, a
  client-registration policy for anonymous DCR, limited to trusted hosts. In both
  cases, the existing audience mapper.
- **Auth0:** turn on Dynamic Application Registration, and set the API identifier to
  the public `https://.../mcp` URL.

Each section also covers allowlisting `160.79.104.0/21` at the edge, if the endpoint is
not open to the internet.

### D5. "Add to Claude" link

The guide documents the custom-connector install link,
`https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=<name>&connectorUrl=<url-encoded MCP URL>`,
so operators can hand users one click instead of a URL to paste.

### D6. One authorization layer for both protocol revisions

D1 and D2 live in the servlet filter chain, which runs before Spring AI hands the
request to either MCP server. The challenge, the metadata document, and audience
validation are therefore identical under `stateless` and `modern`. The 2026-07-28
revision keeps discovery on `401` + RFC 9728 `resource_metadata`. It does not require
`server/discover` to be anonymous, so challenging it is compliant. Every authorization
test runs under both protocols.

**For Claude, the guide recommends the default `stateless` deployment.** Claude's
connector docs say it follows the 2025-03-26, 2025-06-18 and 2025-11-25 authorization
specifications and say nothing about 2026-07-28. Spring AI serves one protocol per
deployment, so a `modern` deployment works only for clients that speak 2026-07-28.
Whether Claude can use one is tested in the end-to-end run, not assumed.

*Alternative considered:* serve both protocols on one endpoint. The 2026-07-28 spec
allows dual-protocol servers, but Spring AI 2.1.0 selects a single server by
`@ConditionalOnProperty`. This would mean replacing Spring AI's server wiring, which is
out of scope.

## Risks / Trade-offs

- [`mcp-server-security` 0.1.14 sends `resource_metadata` without quotes] → Spring
  Security's `BearerTokenAuthenticationEntryPoint` writes
  `Bearer resource_metadata="..."`. This was confirmed in 7.1.1's source, and 7.2.0 (on
  `main` with Boot 4.2.0) still builds the `resource_metadata` parameter itself. 0.1.14's
  `BearerResourceMetadataTokenAuthenticationEntryPoint` rewrites it as
  `resource_metadata=https://...` with no quotes, which RFC 9110 auth-param grammar
  does not allow. It is unknown whether Claude accepts that form. The bug is
  spring-ai-community/mcp-security#117, fixed on `main` by PR #144 (merged 2026-11-30)
  but not yet released. Bump `mcp-server-security` to the first release that contains
  #144 before D1 ships. Override the entry point locally only if no release appears.
- [Clients relying on anonymous `initialize`/`tools/list` break] → Called out as
  **BREAKING** in the proposal and release notes. Such clients already failed on every
  `tools/call`.
- [Existing tests or the native-http Docker smoke test call `/mcp` without a token] →
  Audit `McpClientIntegrationTest`, `DockerImageHttpIntegrationTest`, and the
  HTTP-profile tests. Expect `401`, or run them unsecured, explicitly.
- [Testing the challenge needs a reachable issuer, because `NimbusJwtDecoder` resolves
  it eagerly] → Use the Keycloak Testcontainer from the existing keycloak doc, or a
  local stub that serves the OpenID discovery document and JWKS.
- [Forged `X-Forwarded-*` headers] → `NATIVE` honors them only from trusted proxies
  (D2).
- [A misconfigured proxy that drops `X-Forwarded-Proto`] → The metadata `resource`
  reads `http://`, and Claude fails discovery. The guide includes a
  `curl -i https://<host>/mcp` check that the `resource_metadata` link starts with
  `https://`.
- [Open DCR at the IdP lets anyone register clients] → Registered clients get no
  roles or scopes beyond defaults. Tool access still needs the scopes from #284.
  Keycloak's trusted-hosts policy narrows registration further.
- [Native image and SSL bundles] → Verify built-in TLS on the native-http image before
  documenting it as supported there.
- [No step-up for missing scopes] → For a valid token that lacks the scope a call needs,
  2026-07-28 says the server SHOULD answer `403` with `error="insufficient_scope"` and
  the required `scope`, so the client can ask for more. This design keeps #284's
  behavior instead: the tool result has `isError: true` with HTTP `200`. That is
  compliant with a SHOULD, but a modern client will not prompt the user to grant more
  scope. Modern requests name the tool in the `Mcp-Name` header, which makes an
  HTTP-layer mapping from tool to scope possible as a follow-up. The `scope` parameter
  on the initial challenge waits on spring-ai-community/mcp-security#25.
- [DCR is deprecated in 2026-07-28] → The guides lead with CIMD (D4). An IdP that offers
  only DCR still works for Claude today, which supports both.
- [Existing tests authenticate after the security chain] →
  `McpModernProtocolMethodSecurityTest` authenticates through a test filter registered
  after Spring Security. Once `/mcp` requires authentication, the chain rejects the
  request first. That test, and `MethodSecurityEnforcementTest` if it does the same,
  move to real bearer tokens from the test issuer.
- [Large tool results] → Claude caps results at about 150k characters. Not addressed
  here; `search` row limits already bound typical responses.

## Migration Plan

1. Ship the change in a release whose notes flag the breaking `/mcp` behavior and the
   new `server.forward-headers-strategy` default.
2. Operators behind a proxy confirm it sends `X-Forwarded-Proto` and `X-Forwarded-Host`.
   Operators whose proxy is outside private ranges set
   `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`.
3. Rollback: redeploy the previous image tag. No data or schema state is involved.

## Open Questions

- Does Claude speak the 2026-07-28 revision? Its connector docs name only the 2025
  authorization specifications. The answer decides whether the Claude guide may
  mention `MCP_PROTOCOL=modern`; the code and tests are the same either way (D6).
- Does the claude.ai custom-connector form still accept a pre-registered OAuth client
  ID and secret? In spring-ai-community/mcp-security#42 (2026-03-20), the maintainer
  said Claude Code takes `--client-id`/`--client-secret` and that Claude Desktop had a
  client ID/secret form ("IIRC paid plan"). If that holds on claude.ai today, the guide
  can also cover IdPs without DCR (for example Okta, or Keycloak realms where DCR is
  disabled).
