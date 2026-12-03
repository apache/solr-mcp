# Proposal

## Why

Claude reaches remote MCP servers as **custom connectors**: a user or org Owner pastes an
`https://` URL, and Claude connects from Anthropic's infrastructure, discovers the
authorization server from a `401` challenge, and runs the OAuth flow itself. solr-mcp's
HTTP mode cannot be used this way today. `/mcp` is `permitAll`, so an anonymous Claude
gets `200` on `initialize` and an `Access Denied` result on every tool call; it never
sees a challenge and never starts OAuth. Behind a TLS-terminating proxy the server also
believes it is on `http://`, so the protected resource metadata and the expected token
audience name a URL Claude did not dial.

The fit is a self-hosted connector, not a hosted service: each organization runs one
solr-mcp next to its own Solr (the single-tenant model in
`docs/security/deployment-model.md`), sets `SOLR_URL` at deploy time, and publishes the
MCP endpoint over HTTPS. Users then add that URL to Claude. A Claude Directory listing is
out of scope until Anthropic confirms a URL-pattern listing can accept arbitrary customer
domains.

## What Changes

- **BREAKING (HTTP mode, OAuth configured):** an unauthenticated request to `/mcp`
  receives `401` with `WWW-Authenticate: Bearer resource_metadata="<https URL>"` instead
  of a `200`. This applies under both protocol settings: anonymous `initialize`, `server/discover`
  (with `MCP_PROTOCOL=modern`) and `tools/list` stop working; clients that already
  send a bearer token are unaffected. Per-tool `@PreAuthorize` checks stay as they are.
- The server derives its public origin (scheme, host, port) from trusted
  `X-Forwarded-*` headers when it runs behind a reverse proxy, so the protected resource
  metadata `resource`, the `resource_metadata` link, and audience validation all use the
  public `https://` URL.
- The HTTP profile can terminate TLS itself through a Spring Boot SSL bundle (PEM
  certificate and key), for deployments without an ingress.
- A new client guide documents the custom-connector path end to end: deploying behind
  HTTPS, allowlisting Anthropic's egress range, registering Claude's OAuth callback and
  enabling dynamic client registration at the IdP, and adding the connector (including
  an "Add to Claude" link).

Out of scope: a Claude Directory listing, per-user Solr URLs or credentials at connect
time, multi-tenancy, static-header (API key) auth, and tool title/annotation changes
needed only for directory review.

## Capabilities

### New Capabilities
- `http-authorization`: how the HTTP transport authenticates MCP requests: the `401`
  challenge, protected resource metadata, and token audience validation.
- `http-public-endpoint`: how the HTTP transport is exposed on a public HTTPS URL:
  TLS termination (built-in or at a proxy) and the public origin it reports.

### Modified Capabilities
<!-- None: openspec/specs/ is empty. -->

## Impact

- **Code:** `security/HttpSecurityConfiguration.java` (the `/mcp` rule);
  `application-http.properties` (forwarded-header strategy, optional SSL bundle
  properties).
- **Tests:** new HTTP-profile integration tests asserting the challenge and the
  metadata document. They run under both the default `stateless` protocol and
  `MCP_PROTOCOL=modern` (2026-07-28), and need a reachable issuer because the JWT
  decoder resolves the issuer eagerly. `McpModernProtocolMethodSecurityTest` moves from
  its after-chain test-user filter to bearer tokens. `MethodSecurityEnforcementTest`,
  `McpClientIntegrationTest` and the Docker HTTP tests need checking for anonymous
  `/mcp` calls.
- **Docs:** new `docs/clients/claude-connector.md`; updates to `docs/security/http.md`,
  `docs/modern-protocol.md` (authorization is the same in both modes),
  `docs/security/keycloak.md`, `docs/security/auth0.md` (CIMD or DCR, callback URL),
  `docs/clients/README.md`, and README client list.
- **Operators:** deployments that relied on anonymous `tools/list` must send a token.
  Deployments behind a proxy must forward `X-Forwarded-Proto`/`Host`.
- **Dependencies:** none new; `mcp-server-security` 0.1.14 already provides the
  challenge entry point and metadata endpoint.
