# Tasks

Integration tests in this change that exercise HTTP behavior use
`@SpringBootTest(webEnvironment = RANDOM_PORT)` with `@AutoConfigureRestTestClient` (or
`java.net.http.HttpClient`). That way requests cross a real socket into the embedded
Tomcat. Never use `MockMvc`: it skips Tomcat valves such as `RemoteIpValve`.
`spring-boot-resttestclient` already arrives with `spring-boot-starter-webmvc-test`.

## 1. Dependency

- [ ] 1.1 Check Maven Central for an `org.springaicommunity:mcp-server-security` release
      newer than 0.1.14 that contains spring-ai-community/mcp-security PR #144 (quoted
      `resource_metadata`). If one exists, bump `mcp-server-security` in
      `gradle/libs.versions.toml` and verify `./gradlew build` passes. If none exists, keep
      0.1.14, and track the bump as the blocker for group 2's quoted-header assertions.
      Override the entry point locally only if the user agrees.

## 2. Challenge on `/mcp` (spec: http-authorization)

- [ ] 2.1 Add an HTTP-profile test fixture with a reachable issuer that serves the OpenID
      discovery document and a JWKS, and can mint signed JWTs with a chosen `aud`,
      `exp` and authorities. It must work with `NimbusJwtDecoder.withIssuerLocation`,
      which resolves the issuer eagerly. Verify a `RANDOM_PORT` `@SpringBootTest` with
      `spring.security.oauth2.resourceserver.jwt.issuer-uri` pointed at it starts.
- [ ] 2.2 Write the challenge integration tests that fail first, with an issuer
      configured. Put them in an abstract base class with two concrete subclasses: one
      default (`stateless`, 2025 revisions) and one with `MCP_PROTOCOL=modern`
      (2026-07-28, sending `Mcp-Method`, `Mcp-Name` and `MCP-Protocol-Version`).
      - Anonymous requests get `401`: `initialize`, `tools/list` and `tools/call` in
        stateless mode; `server/discover`, `tools/list` and `tools/call` in modern mode.
      - `WWW-Authenticate` contains `resource_metadata="<absolute URL>"` with the quotes.
      - `GET /.well-known/oauth-protected-resource/mcp` returns `resource` and
        `authorization_servers[0]`, asserted with JsonPath.
      - `/actuator/health` gets `200` and `/actuator/sbom/application` gets `401`.

      Verify both subclasses fail against the current `permitAll` rule. The quote
      assertion depends on task 1.1.
- [ ] 2.3 Change the `/mcp` rule in `HttpSecurityConfiguration` from `permitAll()` to
      `authenticated()`, and update its comment to cite the library default (design D1,
      D6). Verify both task 2.2 subclasses pass.
- [ ] 2.4 Add token-handling tests to the same base class, so both protocols run them.
      A valid token with the right `aud` gets `200`. A wrong `aud`, an expired token
      or a malformed token gets `401`. A valid token lacking a tool's authority gets
      `200` with `isError: true` and access denied. Verify with
      `./gradlew test --tests "*Security*"`.
- [ ] 2.5 Move `McpModernProtocolMethodSecurityTest` from its after-chain
      `TEST_USER_HEADER` filter to bearer tokens from the task 2.1 issuer. Check
      `MethodSecurityEnforcementTest` and `DistributedTracingTest` for the same pattern
      and migrate them if needed. Extend `HttpSecurityFilterChainTest` (no issuer) to
      assert anonymous `POST /mcp` gets `403`. Confirm `McpClientIntegrationTest`
      (`http.security.enabled=false`) still connects anonymously. Verify all of them
      pass.
- [ ] 2.6 Update `docs/security/http.md`: `/mcp` now challenges in both protocol
      revisions, `initialize`, `server/discover` and `tools/list` are no longer
      anonymous (marked breaking), and clients that do OAuth discovery start the flow
      on their own. Update `docs/modern-protocol.md` to say that authorization works the
      same in both modes. Update the client guides in `docs/clients/` that present a
      static bearer header as the only working path, so they offer OAuth discovery
      first and the header as a fallback. Verify with
      `grep -rn "Access Denied\|static bearer" docs/` that no stale claim remains.
- [ ] 2.7 Run `./gradlew build` and `./gradlew nativeTest -Pnative`. Verify both are green,
      with no skipped container tests.

## 3. Public origin behind a proxy (spec: http-public-endpoint)

- [ ] 3.1 Write a `RANDOM_PORT` + `RestTestClient` integration test. From loopback, which
      Boot's default `internal-proxies` trusts, send `X-Forwarded-Proto: https` and
      `X-Forwarded-Host: mcp.example.org`. Assert that the metadata `resource` and the
      challenge's `resource_metadata` link use `https://mcp.example.org`. Verify the test
      fails before task 3.2.
- [ ] 3.2 Set `server.forward-headers-strategy=native` in `application-http.properties`
      (design D2). Verify the task 3.1 test passes.
- [ ] 3.3 Add a test where `server.tomcat.remoteip.internal-proxies` excludes loopback.
      In Boot 4.2 it is a CIDR list such as `10.0.0.0/8`, not the regex shown in the
      Boot how-to. Forwarded headers must be ignored and `resource` must not contain
      the forged host. Add a test where a token with `aud=https://mcp.example.org/mcp`
      is accepted through the forwarded origin. Verify both pass.
- [ ] 3.4 Add a "Running behind a reverse proxy" section to `docs/security/http.md`.
      Cover the required headers (with an nginx snippet), setting
      `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` as a CIDR list for proxies outside
      private ranges, and a `curl -i https://<host>/mcp` check that the
      `resource_metadata` link starts with `https://`. Verify the curl check against a
      local nginx or Caddy in front of `bootRun`.

## 4. Built-in TLS (spec: http-public-endpoint)

- [ ] 4.1 Write an integration test that starts the HTTP profile with
      `spring.ssl.bundle.pem.webserver.keystore.*` and `server.ssl.bundle=webserver`,
      using a test certificate generated at test time, or a fixture that passes the
      `rat` check. Assert a TLS handshake and that anonymous `POST /mcp` behaves as in
      group 2. Verify it passes, and that tests without these properties still start
      on plain HTTP.
- [ ] 4.2 Build the native-http image (`./gradlew bootBuildImage -Pnative -Pprofile=http`)
      and run it with the `SPRING_SSL_BUNDLE_PEM_WEBSERVER_*` and `SERVER_SSL_BUNDLE`
      environment variables. Verify `curl --cacert <cert> https://localhost:8080/actuator/health`
      returns `200`. If it fails, record built-in TLS as JVM-image-only in the docs.
- [ ] 4.3 Document the built-in TLS environment variables, including
      `..._RELOAD_ON_UPDATE`, in `docs/security/http.md`, with a `docker run` example
      for the Jib image (and the native-http image if task 4.2 passed). Verify the
      example runs as written.

## 5. Identity provider and connector guides

- [ ] 5.1 Add a "Claude connector" section to `docs/security/keycloak.md` that leads
      with CIMD, if the Keycloak version the repo targets supports it (check the
      Keycloak release notes). Otherwise, or as the fallback, document anonymous DCR
      with a trusted-hosts client-registration policy. Also cover the callback
      `https://claude.ai/api/mcp/auth_callback`, PKCE S256, and the audience mapper set
      to the public `https://.../mcp` URL. Verify the chosen registration path against
      the compose Keycloak: a CIMD authorization request succeeds, or an anonymous DCR
      request returns `201`.
- [ ] 5.2 Add the same section to `docs/security/auth0.md`: enable Dynamic Application
      Registration (or CIMD, if Auth0 offers it), set the API identifier to the public
      `https://.../mcp` URL, and allow the callback. Verify the steps against an Auth0
      dev tenant.
- [ ] 5.3 Answer the design's open questions on claude.ai:
      - Does the custom-connector form accept a pre-registered OAuth client ID and
        secret?
      - Does Claude speak the 2026-07-28 revision? Check by adding a
        `MCP_PROTOCOL=modern` deployment through the tunnel from task 6.1.

      While doing so, record whether Claude sends the RFC 8707 `resource` parameter, by
      inspecting the authorization request at the IdP. Record the answers in design.md
      and adjust tasks 5.1, 5.2 and 5.4 to match.
- [ ] 5.4 Write `docs/clients/claude-connector.md`. Cover:
      - one solr-mcp per Solr, with `SOLR_URL` set by the operator (link
        `deployment-model.md`);
      - the default `stateless` protocol as the recommended deployment, and
        `MCP_PROTOCOL=modern` only if task 5.3 showed Claude speaks it;
      - a public HTTPS endpoint, or an edge allowlist for `160.79.104.0/21`;
      - IdP setup (links to 5.1 and 5.2);
      - adding the connector on claude.ai (Owner on Team and Enterprise);
      - the "Add to Claude" link format;
      - troubleshooting with the curl check from 3.4.

      Link it from `docs/clients/README.md` and the README client list. Verify every
      link resolves.

## 6. End-to-end verification

- [ ] 6.1 Expose a local Jib JVM image (with Solr from `compose.yaml` and Keycloak set up
      per 5.1) through a public HTTPS tunnel such as Cloudflare Tunnel. Add it as a
      custom connector on claude.ai, complete the OAuth flow, and call every tool once.
      Repeat with `MCP_PROTOCOL=modern`. Verify every call succeeds in the default mode,
      record the modern result for task 5.3, and record both runs (date, client,
      protocol, tools) in the PR description.
- [ ] 6.2 Run `./gradlew build`, `./gradlew nativeTest -Pnative`,
      `./gradlew dockerIntegrationTest`, and
      `./gradlew dockerIntegrationTest -Pnative -Pprofile=http`. Verify all are green
      with no skipped tests.
- [ ] 6.3 Build the modern native-http image
      (`MCP_PROTOCOL=modern ./gradlew bootBuildImage -Pnative -Pprofile=http`, since AOT
      fixes the protocol at build time). Run it with an issuer configured, and verify
      that anonymous `server/discover` gets `401` with a quoted `resource_metadata`
      link, and that a bearer token from the issuer reaches `tools/list`.

## Workflow follow-up

- Release notes for the shipping version flag the breaking `/mcp` behavior and the new
  `server.forward-headers-strategy=native` default.
- Follow-up idea, outside this change: in modern mode, answer missing scopes with a
  `403` `insufficient_scope` step-up, by mapping `Mcp-Name` to tool scopes (design
  Risks).
- Archive the change after review and merge, then verify that
  `openspec/specs/http-authorization` and `openspec/specs/http-public-endpoint` exist.
- Separately and later: ask `mcp-review@anthropic.com` whether a URL-pattern directory
  listing can accept arbitrary customer domains, before any directory submission.
