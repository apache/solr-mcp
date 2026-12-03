# Spec Delta

## Purpose

Defines how the HTTP transport is served on a public HTTPS URL, either behind a
TLS-terminating reverse proxy or with TLS built in. Every URL the server reports must
name the address clients actually dial.

## ADDED Requirements

### Requirement: Public origin is taken from a trusted reverse proxy
When a request arrives from a trusted proxy address, the server SHALL use the
`X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-Port` headers as the request's
scheme, host and port. This SHALL apply to every URL it generates: the challenge's
`resource_metadata` link, the metadata `resource`, and the expected token audience.

#### Scenario: TLS terminated at a proxy
- **GIVEN** a proxy at a trusted address forwards `https://mcp.example.org/mcp` to the server over plain HTTP with `X-Forwarded-Proto: https` and `X-Forwarded-Host: mcp.example.org`
- **WHEN** the proxy forwards `GET /.well-known/oauth-protected-resource/mcp`
- **THEN** `resource` is `https://mcp.example.org/mcp`

#### Scenario: Challenge behind a proxy
- **GIVEN** the same trusted proxy and an issuer URI is configured
- **WHEN** the proxy forwards `POST /mcp` without a token
- **THEN** the `resource_metadata` link in `WWW-Authenticate` starts with `https://mcp.example.org/`

#### Scenario: Token audience behind a proxy
- **GIVEN** the same trusted proxy
- **WHEN** the proxy forwards `POST /mcp` with a valid token whose `aud` is `https://mcp.example.org/mcp`
- **THEN** the request is processed with status `200`

### Requirement: Forwarded headers from untrusted senders are ignored
The server SHALL ignore `X-Forwarded-*` headers on requests from addresses outside the
trusted-proxy set, and SHALL use the connection's own scheme and `Host` instead. By
default, loopback and private-network addresses are trusted. Operators SHALL be able to
change the trusted set through configuration.

#### Scenario: Spoofed forwarded host
- **GIVEN** the client address is not a trusted proxy
- **WHEN** the client sends `GET /.well-known/oauth-protected-resource/mcp` with `X-Forwarded-Host: attacker.example`
- **THEN** `resource` does not contain `attacker.example`

#### Scenario: Operator narrows the trusted set
- **GIVEN** the trusted-proxy set is configured so that it excludes the client's address
- **WHEN** that client sends `X-Forwarded-Proto: https` over plain HTTP
- **THEN** URLs in the response use the `http` scheme

### Requirement: TLS can be served directly
When an operator supplies a PEM certificate and private key through configuration, the
server SHALL serve the MCP endpoint over HTTPS on its HTTP port, using that certificate.
This SHALL be possible without changing the image or adding files to it.

#### Scenario: Certificate supplied
- **GIVEN** the operator supplies a certificate and key for `mcp.example.org` via environment variables
- **WHEN** a client opens a TLS connection to the server port
- **THEN** the handshake completes with the supplied certificate
- **AND** `POST /mcp` over that connection behaves as specified in `http-authorization`

#### Scenario: No certificate supplied
- **GIVEN** no certificate or key is configured
- **WHEN** the server starts in HTTP mode
- **THEN** startup succeeds and the endpoint is served over plain HTTP, unchanged from previous releases
