# Spec Delta

## Purpose

Defines how the HTTP transport authenticates MCP requests so that OAuth-capable MCP
clients, including Claude custom connectors, can discover the authorization server and
obtain a token without manual setup. The requirements hold for every MCP protocol
revision the HTTP transport can be configured to serve.

## ADDED Requirements

### Requirement: Unauthenticated MCP requests are challenged
When HTTP security is enabled and an issuer URI is configured, the server SHALL answer
any request to the MCP endpoint that carries no bearer token with HTTP `401`. It SHALL
NOT process the JSON-RPC message. This applies to every MCP method, including
`initialize` and `tools/list`. With no issuer configured, the request SHALL be refused
with `403`.

#### Scenario: Initialize without a token
- **WHEN** a client sends `POST /mcp` with an `initialize` request and no `Authorization` header
- **THEN** the response status is `401`
- **AND** the response body contains no JSON-RPC result

#### Scenario: Tool call without a token
- **WHEN** a client sends `POST /mcp` with a `tools/call` request and no `Authorization` header
- **THEN** the response status is `401` and the tool is not invoked

#### Scenario: No authorization server configured
- **GIVEN** HTTP security is enabled and no issuer URI is configured
- **WHEN** a client sends `POST /mcp` without a token
- **THEN** the response status is `403` and no tool is invoked
- **AND** the response carries no `resource_metadata` link

### Requirement: Authorization is the same in every protocol revision
Authentication, the challenge, protected resource metadata and token validation SHALL
behave identically whichever revision the server is configured for: the 2025 revisions
(the default) or the 2026-07-28 revision. Authentication SHALL happen before the
request reaches the MCP protocol layer. This includes the 2026-07-28 `server/discover`
method.

#### Scenario: Discover without a token, 2026-07-28 revision
- **GIVEN** the server is configured for the 2026-07-28 revision and an issuer URI is configured
- **WHEN** a client sends `POST /mcp` with a `server/discover` request, `Mcp-Method: server/discover` and `MCP-Protocol-Version: 2026-07-28`, and no `Authorization` header
- **THEN** the response status is `401`
- **AND** `WWW-Authenticate` contains `resource_metadata="<absolute URL>"`, with the double quotes

#### Scenario: Tool call without a token, 2026-07-28 revision
- **GIVEN** the server is configured for the 2026-07-28 revision and an issuer URI is configured
- **WHEN** a client sends `POST /mcp` with a `tools/call` request, `Mcp-Method: tools/call` and `Mcp-Name: list-collections`, and no `Authorization` header
- **THEN** the response status is `401` and the tool is not invoked

#### Scenario: Valid token, 2026-07-28 revision
- **GIVEN** the server is configured for the 2026-07-28 revision
- **WHEN** a client sends `POST /mcp` with a `tools/call` request and a valid token whose `aud` is the MCP endpoint URL
- **THEN** the request is processed and the JSON-RPC response is returned with status `200`

### Requirement: The challenge links to protected resource metadata
When an issuer URI is configured, the `401` response SHALL carry a header of the form
`WWW-Authenticate: Bearer resource_metadata="<url>"`. Here `<url>` is the absolute URL
of the server's protected resource metadata document for the MCP endpoint. The value
SHALL be a quoted string, as RFC 9110 auth-param grammar requires.

#### Scenario: Challenge header format
- **GIVEN** an issuer URI is configured
- **WHEN** a client sends `POST /mcp` without a token to `https://mcp.example.org/mcp`
- **THEN** the `WWW-Authenticate` header starts with `Bearer`
- **AND** it contains `resource_metadata="https://mcp.example.org/.well-known/oauth-protected-resource/mcp"`, with the double quotes

### Requirement: Protected resource metadata is published
The server SHALL serve an RFC 9728 protected resource metadata document for the MCP
endpoint, without authentication, at `/.well-known/oauth-protected-resource/mcp`. Its
`resource` SHALL equal the MCP endpoint URL the client used. The first entry of its
`authorization_servers` SHALL be the configured issuer URI.

#### Scenario: Metadata document contents
- **GIVEN** the issuer URI is `https://idp.example.org/realms/solr`
- **WHEN** a client sends `GET /.well-known/oauth-protected-resource/mcp` without a token to host `mcp.example.org` over HTTPS
- **THEN** the response status is `200`
- **AND** `resource` is `https://mcp.example.org/mcp`
- **AND** the first element of `authorization_servers` is `https://idp.example.org/realms/solr`

### Requirement: Tokens must be issued for this server
The server SHALL accept a bearer token only if it is a valid, unexpired JWT from the
configured issuer whose `aud` claim contains the MCP endpoint URL the client used. Any
other token SHALL get a `401` response.

#### Scenario: Valid token for this server
- **WHEN** a client sends `POST /mcp` with a valid token whose `aud` is `https://mcp.example.org/mcp` to `https://mcp.example.org/mcp`
- **THEN** the request is processed and the JSON-RPC response is returned with status `200`

#### Scenario: Token issued for another resource
- **WHEN** a client sends `POST /mcp` with a valid token whose `aud` is `https://other.example.org/mcp`
- **THEN** the response status is `401`

#### Scenario: Expired or malformed token
- **WHEN** a client sends `POST /mcp` with an expired, unsigned, or malformed bearer token
- **THEN** the response status is `401`

### Requirement: Per-tool authorization still applies to authenticated callers
An authenticated request SHALL still be subject to each tool's own authorization rules.
When a valid token lacks a tool's required authority, the call SHALL return an MCP tool
error, not an HTTP authentication failure.

#### Scenario: Authenticated but not authorized for a tool
- **GIVEN** a valid token that lacks the authority a tool requires
- **WHEN** the client calls that tool
- **THEN** the HTTP status is `200`
- **AND** the tool result has `isError` set to true and reports that access was denied

### Requirement: Health endpoint stays anonymous
The health endpoint SHALL remain reachable without a token, so load balancers and
orchestrators can probe it. Other actuator endpoints SHALL require authentication.

#### Scenario: Health probe without a token
- **WHEN** a client sends `GET /actuator/health` without a token
- **THEN** the response status is `200`

#### Scenario: Other actuator endpoint without a token
- **GIVEN** an issuer URI is configured
- **WHEN** a client sends `GET /actuator/sbom/application` without a token
- **THEN** the response status is `401`

### Requirement: Security can be disabled for local development
When HTTP security is explicitly disabled, the server SHALL accept MCP requests without
a token and SHALL NOT send authentication challenges.

#### Scenario: Security disabled
- **GIVEN** HTTP security is disabled
- **WHEN** a client sends `POST /mcp` with an `initialize` request and no token
- **THEN** the response status is `200` and the JSON-RPC result is returned
