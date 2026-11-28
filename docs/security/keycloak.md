# Keycloak Authentication Guide for Solr MCP Server

This guide covers setting up [Keycloak](https://www.keycloak.org/) as an OAuth2/OpenID Connect identity provider for the Solr MCP Server running in HTTP mode.

## Table of Contents

- [Overview](#overview)
- [Prerequisites](#prerequisites)
- [Quick Start](#quick-start)
- [Keycloak Setup](#keycloak-setup)
  - [Running Keycloak](#running-keycloak)
  - [Creating a Realm](#creating-a-realm)
  - [Creating the Solr Scopes and Roles](#creating-the-solr-scopes-and-roles)
  - [Creating Clients](#creating-clients)
  - [Configuring the Audience Claim](#configuring-the-audience-claim)
  - [Creating Test Users](#creating-test-users)
- [Spring Boot Configuration](#spring-boot-configuration)
- [Running the Server](#running-the-server)
- [Testing Authentication](#testing-authentication)
- [Connecting an MCP Client](#connecting-an-mcp-client)
- [Configuring a Spring AI MCP Client](#configuring-a-spring-ai-mcp-client)
- [User Management Options](#user-management-options)
  - [Manual User Creation](#manual-user-creation)
  - [Identity Brokering (GitHub, Google, etc.)](#identity-brokering-github-google-etc)
  - [Self-Registration](#self-registration)
  - [REST API](#rest-api)
  - [JSON Import](#json-import)
  - [Custom User Storage SPI](#custom-user-storage-spi)
- [GitHub Identity Provider Setup](#github-identity-provider-setup)
- [Scoped Access Control and Realm Roles](#scoped-access-control-and-realm-roles)
- [Troubleshooting](#troubleshooting)

## Overview

The Solr MCP Server supports OAuth2 authentication via JWT tokens. Keycloak acts as the authorization server, issuing tokens that the MCP server validates. This enables:

- Centralized user management
- Single Sign-On (SSO) across multiple applications
- Integration with external identity providers (GitHub, Google, LDAP, etc.)
- Fine-grained role-based access control

### Authentication Flow

```
User                    MCP Client            Keycloak              Solr MCP Server
  │                        │                     │                        │
  │─── Request Access ────►│                     │                        │
  │                        │─── Auth Request ───►│                        │
  │◄────────────────────── Login Page ◄──────────│                        │
  │─── Credentials ───────────────────────────────►                       │
  │                        │◄─── JWT Token ──────│                        │
  │                        │─── API Request + Token ────────────────────►│
  │                        │                     │      (validates JWT)   │
  │                        │◄─────────────────────────── Response ────────│
  │◄─── Result ────────────│                     │                        │
```

### Two ordering constraints

Both of these will stop the server from starting if you get them wrong, so they
are worth internalising before you run anything:

1. **The realm must exist before `bootRun`.** The MCP server builds its
   `NimbusJwtDecoder` *eagerly*, during Spring context refresh, by fetching
   `$OAUTH2_ISSUER_URI/.well-known/openid-configuration`. If that URL does not
   resolve, the application context fails to refresh and the process exits.
   This is not a lazy, first-request failure.
2. **Keycloak needs ~20-40s to become ready.** `docker run -d` returns
   immediately; the realm endpoints do not exist yet. Poll before continuing.

The Quick Start below is ordered to satisfy both.

## Prerequisites

- Docker (for running Keycloak)
- Java 25 (for Solr MCP Server)
- Gradle (for building the server)
- `curl` and [`jq`](https://jqlang.github.io/jq/) (for the scripted setup below)

You do **not** need to start Solr yourself. `application-http.properties` sets
`spring.docker.compose.enabled=true`, so `./gradlew bootRun` starts the Solr,
ZooKeeper, LGTM and Keycloak containers from `compose.yaml` before the
application context comes up.

## Quick Start

> **The `http` profile now brings its own Keycloak.** `compose.yaml` defines a `keycloak` service
> that imports `keycloak/solr-mcp-realm.json` on startup, so the realm, both clients and the
> audience mapper exist before the server asks for a token — and because the service declares a
> healthcheck, Spring Boot waits for it rather than failing on an unresolvable issuer. Point the
> server at the imported realm and start it; Spring Boot's Docker Compose support brings Keycloak up
> (it sits behind the `http` compose profile, so start it by hand with
> `docker compose --profile http up -d` if you are not using `bootRun`):
>
> ```bash
> export PROFILES=http
> export OAUTH2_ISSUER_URI=http://localhost:8180/realms/solr-mcp
> ./gradlew bootRun
> ```
>
> The imported realm provides `solr-mcp-service` (confidential, service accounts, secret
> `dev-only-not-a-secret`) for machine-to-machine callers, `solr-mcp-client` (public) for MCP
> Inspector, and `testuser` / `testpassword`. These are development credentials committed on
> purpose; a real deployment provisions its own. With this realm, skip the client-creation steps
> below and use `solr-mcp-service` / `dev-only-not-a-secret` wherever a confidential client is needed.
>
> The manual walkthrough below remains the reference for what that import contains, and for setting
> the same thing up against an existing Keycloak. It binds its own container to the same port,
> 8180, so use one or the other: if you follow it, start the server with
> `SPRING_DOCKER_COMPOSE_ENABLED=false` so Boot does not bring up a second Keycloak.

This block is runnable end to end — copy the whole thing. It waits for
Keycloak, creates the realm, the `solr:*` scopes and roles, the client, audience
mapper and test user, verifies the realm resolves, and only then starts the server.

```bash
# ── 1. Start Keycloak ────────────────────────────────────────────────────────
docker run -d --name keycloak \
  -p 8180:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin \
  -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  quay.io/keycloak/keycloak:26.0 start-dev

KC=http://localhost:8180
# Must match the MCP server's canonical resource URI. Confirm it at runtime with
#   curl -s http://localhost:8080/.well-known/oauth-protected-resource/mcp | jq -r .resource
MCP_AUDIENCE=http://localhost:8080/mcp

# Keycloak's container is up long before its HTTP endpoints are. Wait for them.
echo "Waiting for Keycloak..."
until curl -sf "$KC/realms/master/.well-known/openid-configuration" >/dev/null; do
  sleep 2
done
echo "Keycloak ready."

# ── 2. Configure the realm, scopes, client and user ──────────────────────────
ADMIN_TOKEN=$(curl -s -X POST "$KC/realms/master/protocol/openid-connect/token" \
  -d client_id=admin-cli -d username=admin -d password=admin \
  -d grant_type=password | jq -r .access_token)

# 2a. Realm
curl -s -X POST "$KC/admin/realms" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"realm":"solr-mcp","enabled":true}'

# 2b. The scopes every MCP tool checks, and the roles that gate write and admin.
#
#     Every tool needs solr:read, solr:write or solr:admin; a token with none of
#     them is denied every tool. solr:read is a realm default scope, so every
#     token gets it. solr:write and solr:admin are optional (granted only when the
#     client asks with scope=...) AND mapped to the solr-writer / solr-admin realm
#     roles, so Keycloak leaves them out of the token for users without the role.
#     Without the role mapping any user could request scope=solr:admin.
#
#     This runs before the client is created: a new client inherits the realm's
#     default and optional scopes at creation time, an existing one does not.
for SCOPE in solr:read solr:write solr:admin; do
  curl -s -X POST "$KC/admin/realms/solr-mcp/client-scopes" \
    -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
    -d "{\"name\":\"$SCOPE\",\"protocol\":\"openid-connect\",
         \"attributes\":{\"include.in.token.scope\":\"true\"}}"
done
scope_id() {
  curl -s "$KC/admin/realms/solr-mcp/client-scopes" -H "Authorization: Bearer $ADMIN_TOKEN" \
    | jq -r --arg name "$1" '.[] | select(.name == $name) | .id'
}
curl -s -X PUT -H "Authorization: Bearer $ADMIN_TOKEN" \
  "$KC/admin/realms/solr-mcp/default-default-client-scopes/$(scope_id solr:read)"
for SCOPE in solr:write solr:admin; do
  curl -s -X PUT -H "Authorization: Bearer $ADMIN_TOKEN" \
    "$KC/admin/realms/solr-mcp/default-optional-client-scopes/$(scope_id "$SCOPE")"
done
for ROLE in solr-writer solr-admin; do
  curl -s -X POST "$KC/admin/realms/solr-mcp/roles" \
    -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
    -d "{\"name\":\"$ROLE\"}"
done
map_scope_to_role() {
  curl -s -X POST "$KC/admin/realms/solr-mcp/client-scopes/$(scope_id "$1")/scope-mappings/realm" \
    -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
    -d "[$(curl -s "$KC/admin/realms/solr-mcp/roles/$2" -H "Authorization: Bearer $ADMIN_TOKEN")]"
}
map_scope_to_role solr:write solr-writer
map_scope_to_role solr:admin solr-admin

# 2c. Public client for testing / MCP Inspector.
#
#     protocolMappers: Keycloak does not honour the RFC 8707 `resource=`
#     parameter yet, so an Audience protocol mapper is the supported way to put
#     the MCP server's resource URI into the token's `aud` claim. The MCP server
#     runs validateAudienceClaim(true) and rejects tokens without it.
#
#     directAccessGrantsEnabled: required by the password grant used in
#     "Testing Authentication". It defaults to true in the admin console but to
#     false over the Admin REST API when the payload omits `protocol`, as this
#     one does, so it must be set explicitly here.
curl -s -X POST "$KC/admin/realms/solr-mcp/clients" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "{
        \"clientId\": \"solr-mcp-client\",
        \"publicClient\": true,
        \"directAccessGrantsEnabled\": true,
        \"redirectUris\": [\"http://localhost:6274/*\"],
        \"webOrigins\": [\"http://localhost:6274\"],
        \"protocolMappers\": [{
          \"name\": \"mcp-audience\",
          \"protocol\": \"openid-connect\",
          \"protocolMapper\": \"oidc-audience-mapper\",
          \"config\": {
            \"included.custom.audience\": \"$MCP_AUDIENCE\",
            \"access.token.claim\": \"true\",
            \"id.token.claim\": \"false\"
          }
        }]
      }"

# 2d. Test user. It holds neither role, so its tokens are read-only; see
#     "Scoped Access Control and Realm Roles" to let a user index or administer.
#
#     firstName, lastName and email are REQUIRED. Keycloak 24+ enforces a declarative
#     user profile in which all three are mandatory; for a user missing one,
#     Keycloak's VERIFY_PROFILE check fails each password grant with
#     "Account is not fully set up".
curl -s -X POST "$KC/admin/realms/solr-mcp/users" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{
        "username": "testuser",
        "email": "test@example.com",
        "firstName": "Test",
        "lastName": "User",
        "enabled": true,
        "emailVerified": true,
        "credentials": [
          {"type": "password", "value": "testpassword", "temporary": false}
        ]
      }'

# ── 3. Verify the realm resolves BEFORE starting the server ──────────────────
# The server fails to boot if this is not a 200. See "Two ordering constraints".
if curl -sf "$KC/realms/solr-mcp/.well-known/openid-configuration" >/dev/null; then
  echo "Realm ready."
else
  echo "Realm NOT ready — do not start the server yet."
fi

# ── 4. Run the Solr MCP Server ───────────────────────────────────────────────
# compose.yaml's own keycloak service also binds 8180, so start only Solr and
# ZooKeeper from compose and keep Spring Boot from running compose itself.
docker compose up -d solr zoo
export SPRING_DOCKER_COMPOSE_ENABLED=false
export PROFILES=http
export HTTP_SECURITY_ENABLED=true
export OAUTH2_ISSUER_URI=http://localhost:8180/realms/solr-mcp
./gradlew bootRun
```

To tear the whole thing down again:

```bash
docker rm -f keycloak
docker compose down
```

## Keycloak Setup

The Quick Start automates everything in this section. The steps below are the
equivalent admin-console walkthrough, for when you want to understand or adjust
what the script did.

### Running Keycloak

**Development Mode (Docker):**

```bash
docker run -d --name keycloak \
  -p 8180:8080 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin \
  -e KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
  quay.io/keycloak/keycloak:26.0 start-dev
```

Access the admin console at `http://localhost:8180` and log in with `admin/admin`.

Keycloak takes roughly 20-40 seconds to start serving. `docker run -d` returns
before that, so wait for the endpoint rather than assuming it is up:

```bash
until curl -sf http://localhost:8180/realms/master/.well-known/openid-configuration >/dev/null; do
  sleep 2
done
```

**Production Mode:**

For production deployments, use a proper database backend and TLS:

```bash
docker run -d --name keycloak \
  -p 8443:8443 \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin \
  -e KC_BOOTSTRAP_ADMIN_PASSWORD=<secure-password> \
  -e KC_DB=postgres \
  -e KC_DB_URL=jdbc:postgresql://db-host:5432/keycloak \
  -e KC_DB_USERNAME=keycloak \
  -e KC_DB_PASSWORD=<db-password> \
  -e KC_HOSTNAME=keycloak.example.com \
  -v /path/to/certs:/opt/keycloak/conf/certs:ro \
  -e KC_HTTPS_CERTIFICATE_FILE=/opt/keycloak/conf/certs/tls.crt \
  -e KC_HTTPS_CERTIFICATE_KEY_FILE=/opt/keycloak/conf/certs/tls.key \
  quay.io/keycloak/keycloak:26.0 start
```

### Creating a Realm

1. Log into Keycloak Admin Console: `http://localhost:8180/admin`
2. Click the dropdown in the top-left (shows "master")
3. Click **Create realm**
4. Realm name: `solr-mcp`
5. Click **Create**

> **Create the realm before starting the MCP server.** The server resolves the
> issuer eagerly at startup and will not boot against a realm that does not
> exist. See [Troubleshooting](#troubleshooting).

### Creating the Solr Scopes and Roles

Every MCP tool requires one of `solr:read`, `solr:write` or `solr:admin`, so a
realm without them issues tokens that are denied every tool. Create them
**before the clients**: a new client inherits the realm's default and optional
client scopes when it is created, and an existing client does not pick them up
later.

1. Navigate to **Client scopes** → **Create client scope**
2. Configure:
   - Name: `solr:read`
   - Type: **Default**
   - Protocol: `OpenID Connect`
   - Include in token scope: **ON**
3. Click **Save**
4. Repeat for `solr:write` and `solr:admin` with Type: **Optional**

Optional scopes alone only limit what a client asks for — Keycloak grants an
optional scope with no role mapping to any user who requests it. Tie the write
and admin scopes to roles:

1. Navigate to **Realm roles** → **Create role**, name it `solr-writer`, and
   click **Save**. Repeat for `solr-admin`
2. Navigate to **Client scopes** → `solr:write` → **Scope** tab → **Assign role**,
   filter by realm roles, select `solr-writer`, and click **Assign**
3. Repeat for `solr:admin` with `solr-admin`

A user (or a client's service account) now receives `solr:write` or `solr:admin`
only when the client requests it **and** the user holds the matching role. See
[Scoped Access Control and Realm Roles](#scoped-access-control-and-realm-roles).

> If you created a client before this step, add the scopes to it by hand:
> **Clients** → the client → **Client scopes** → **Add client scope**, adding
> `solr:read` as **Default** and the other two as **Optional**.

### Creating Clients

You need at least one client for applications to authenticate against.

> **The MCP server itself does not need a Keycloak client.** It is a pure
> resource server: `HttpSecurityConfiguration` consumes only the issuer URI and
> validates tokens against the realm's JWKS endpoint. There is no client-id or
> client-secret anywhere in the server configuration. Create clients only for
> the *applications that call it*.

#### Public Client (for testing/MCP Inspector)

1. Navigate to **Clients** → **Create client**
2. Configure:
   - Client ID: `solr-mcp-client`
   - Client type: `OpenID Connect`
3. Click **Next**
4. Client authentication: **OFF** (public client)
5. Authentication flow: leave **Direct access grants** enabled — the password
   grant used in [Testing Authentication](#testing-authentication) needs it
6. Click **Next**
7. Configure access settings:
   - Valid redirect URIs: `http://localhost:6274/*`, `http://localhost:*`
   - Web origins: `http://localhost:6274`
8. Click **Save**

Then add the audience mapper described next — without it, tokens from this
client are rejected.

### Configuring the Audience Claim

The MCP server runs with `validateAudienceClaim(true)` and requires every token
to carry an `aud` claim matching its canonical resource URI. Confirm that URI
from the running server:

```bash
curl -s http://localhost:8080/.well-known/oauth-protected-resource/mcp | jq -r .resource
# http://localhost:8080/mcp
```

That value is derived from the URL the client calls — scheme, host and port
plus `/mcp` — not from a fixed setting. A token whose `aud` is
`http://localhost:8080/mcp` is rejected with `The aud claim is not valid` when
the client dials `http://127.0.0.1:8080/mcp`, and a server reached through a
public hostname expects that hostname. Use the same spelling in the mapper and
in every client.

Keycloak does not honour the RFC 8707 `resource=` parameter yet
([keycloak#41526](https://github.com/keycloak/keycloak/issues/41526)), so the
supported approach is an **Audience** protocol mapper:

1. Navigate to **Clients** → `solr-mcp-client` → **Client scopes**
2. Click the dedicated scope (`solr-mcp-client-dedicated`)
3. **Add mapper** → **By configuration** → **Audience**
4. Configure:

| Field | Value |
|-------|-------|
| Name | `mcp-audience` |
| Included Custom Audience | `http://localhost:8080/mcp` |
| Add to access token | **ON** |

5. Click **Save**

Verify the claim landed:

```bash
TOKEN=$(curl -s -X POST "http://localhost:8180/realms/solr-mcp/protocol/openid-connect/token" \
  -d client_id=solr-mcp-client -d username=testuser \
  -d password=testpassword -d grant_type=password | jq -r .access_token)

jwt_payload() {
  python3 -c "import sys,base64,json;p=sys.argv[1].split('.')[1];p+='='*(-len(p)%4);\
print(json.dumps(json.loads(base64.urlsafe_b64decode(p))))" "$1"
}
jwt_payload "$TOKEN" | jq .aud
# [ "http://localhost:8080/mcp", "account" ]   (the compose-imported realm: "http://localhost:8080/mcp")
jwt_payload "$TOKEN" | jq -r .scope
# profile email solr:read     (order varies; solr:read must be there)
```

If `scope` has no `solr:read`, the client was created before the scopes; see
[Creating the Solr Scopes and Roles](#creating-the-solr-scopes-and-roles).

> Decode with `base64url` semantics and re-pad, as above. The common
> `cut -d. -f2 | base64 -d` one-liner fails on real Keycloak tokens — JWT
> payloads are unpadded base64**url**, so `base64 -d` errors out and, with
> `2>/dev/null`, silently feeds nothing to `jq`. The resulting
> `jq: parse error` looks like a malformed token when the token is fine.

With the realm `compose.yaml` imports, `aud` is just `"http://localhost:8080/mcp"`:
that realm declares its own client scopes, so it has no `roles` scope to add
`account`. If `aud` lacks `http://localhost:8080/mcp`, the mapper is not applied and every request will
fail with `401 ... "The aud claim is not valid"`.

See [`http.md`](./http.md#3-per-idp-setup-for-the-audience-claim) for the
equivalent setup on Auth0 and Okta.

### Creating Test Users

1. Navigate to **Users** → **Add user**
2. Configure:
   - Username: `testuser`
   - Email: `test@example.com`
   - Email verified: **ON**
   - First name: `Test`
   - Last name: `User`
3. Click **Create**
4. Go to the **Credentials** tab
5. Click **Set password**
6. Enter password and disable **Temporary**
7. Click **Save**

> **First name, last name and email are required.** Keycloak's default user profile marks them
> mandatory, and a user missing any one of them cannot obtain a token at all — the token
> endpoint returns `{"error":"invalid_grant","error_description":"Account is not fully
> set up"}`, which does not obviously point at the missing name fields.
>
> **Step 6 matters for the same reason.** Leaving **Temporary** ON attaches an
> `UPDATE_PASSWORD` required action, which fails the token request with that same
> message. The [Troubleshooting](#troubleshooting) section shows how to tell the two
> apart.

A new user holds no `solr-*` role, so its tokens carry only `solr:read`. To let it
index or administer, assign the role under **Users** → `testuser` → **Role
mapping** → **Assign role** (realm roles `solr-writer`, `solr-admin`), and request
the scope when fetching the token, for example `-d "scope=solr:admin"`.

## Spring Boot Configuration

The Solr MCP Server is pre-configured to work with any OAuth2/OIDC provider,
and **no file edits are required** — the environment variables in the Quick
Start are enough. For reference, these are the relevant entries in
`application-http.properties`:

```properties
# Security toggle — HTTP mode is secured by default.
http.security.enabled=${HTTP_SECURITY_ENABLED:true}

# OAuth2 issuer. Format for Keycloak: https://<keycloak-host>/realms/<realm-name>
# The default is deliberately EMPTY: with no issuer set, the filter chain still
# gates every non-permitAll endpoint (401/403) instead of crashing at startup on
# an unreachable placeholder URL.
spring.security.oauth2.resourceserver.jwt.issuer-uri=${OAUTH2_ISSUER_URI:}
```

No code changes are required — `HttpSecurityConfiguration` handles JWT
validation by discovering Keycloak's JWKS endpoint from the issuer URI.

Note the consequence of that discovery being eager: once `OAUTH2_ISSUER_URI`
is set to a **non-empty** value, it must be resolvable at startup. An empty
value is safe; an unreachable one is fatal.

## Running the Server

**With Security Enabled:**

```bash
export PROFILES=http
export HTTP_SECURITY_ENABLED=true
export OAUTH2_ISSUER_URI=http://localhost:8180/realms/solr-mcp
./gradlew bootRun
```

**Without Security (Development Only):**

```bash
export PROFILES=http
export HTTP_SECURITY_ENABLED=false
./gradlew bootRun
```

> These `export`s persist in your shell and are inherited by the Gradle daemon.
> If a later `./gradlew build` behaves oddly, `unset` them and run
> `./gradlew --stop` first.

## Testing Authentication

### Obtain a Token

**Using Resource Owner Password Grant (for testing):**

```bash
curl -X POST "http://localhost:8180/realms/solr-mcp/protocol/openid-connect/token" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  -d "client_id=solr-mcp-client" \
  -d "username=testuser" \
  -d "password=testpassword" \
  -d "grant_type=password"
```

Response:

```json
{
  "access_token": "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9...",
  "expires_in": 300,
  "refresh_token": "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...",
  "token_type": "Bearer"
}
```

### Call the MCP Server

```bash
# Store token in variable
TOKEN=$(curl -s -X POST "http://localhost:8180/realms/solr-mcp/protocol/openid-connect/token" \
  -d "client_id=solr-mcp-client" \
  -d "username=testuser" \
  -d "password=testpassword" \
  -d "grant_type=password" | jq -r '.access_token')

# List the available tools
curl -X POST http://localhost:8080/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","method":"tools/list","id":1}'
```

The `Accept` header is required — the MCP Streamable HTTP transport negotiates
between `application/json` and `text/event-stream`.

### Verify the Token Is Actually Being Validated

`/mcp` is `permitAll()` at the HTTP layer (authorization is enforced per tool),
so it is not the best probe for token validity. Use a protected actuator
endpoint instead:

```bash
curl -s -o /dev/null -w "%{http_code}\n" \
  -H "Authorization: Bearer $TOKEN" http://localhost:8080/actuator/metrics
# 200  → token valid (signature, issuer, expiry and audience all check out)
# 401  → inspect the WWW-Authenticate header for the reason
```

To see *why* a token was rejected:

```bash
curl -s -i -H "Authorization: Bearer $TOKEN" http://localhost:8080/actuator/metrics \
  | grep -i www-authenticate
```

## Connecting an MCP Client

The curl calls above prove the server; this connects a real client. One fact
shapes the setup: **the server does not answer an anonymous `/mcp` request with
`401`** (`/mcp` is `permitAll`, and `@PreAuthorize` denies inside each tool), and
MCP clients start their OAuth flow only on a `401`. A client given just the URL
shows the server as connected, lists every tool, and gets `Access Denied` from
every call — no browser opens. So pass the token yourself.

Keycloak's default access-token lifetime is 300 s, which is shorter than most
trial sessions. Raise it on the realm before handing out tokens (one hour here;
`$ADMIN_TOKEN` comes from the master realm and expires after 60 s, so
re-request it if the call returns `401`). The realm imported by `compose.yaml`
uses the same admin login, client and test user, so the commands below work
against it too:

```bash
KC=http://localhost:8180
MCP_AUDIENCE=http://localhost:8080/mcp
ADMIN_TOKEN=$(curl -s -X POST "$KC/realms/master/protocol/openid-connect/token" \
  -d client_id=admin-cli -d username=admin -d password=admin \
  -d grant_type=password | jq -r .access_token)

curl -s -o /dev/null -w "%{http_code}\n" -X PUT "$KC/admin/realms/solr-mcp" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d '{"accessTokenLifespan":3600}'
# 204
```

Then obtain a token and hand it to the client:

```bash
TOKEN=$(curl -s -X POST "$KC/realms/solr-mcp/protocol/openid-connect/token" \
  -d client_id=solr-mcp-client -d username=testuser \
  -d password=testpassword -d grant_type=password | jq -r .access_token)

# Claude Code
claude mcp add --transport http solr-mcp http://localhost:8080/mcp \
  --header "Authorization: Bearer $TOKEN"
claude mcp list          # solr-mcp: http://localhost:8080/mcp (HTTP) - ✔ Connected

# MCP Inspector, CLI — one tool call, no browser
npx @modelcontextprotocol/inspector --cli http://localhost:8080/mcp --transport http \
  --header "Authorization: Bearer $TOKEN" --method tools/call --tool-name list-collections

# MCP Inspector, web UI — the header applies to the ad-hoc server it opens with
npx @modelcontextprotocol/inspector --server-url http://localhost:8080/mcp --transport http \
  --header "Authorization: Bearer $TOKEN"
```

Note that `claude mcp list` reports `✔ Connected` with or without the header —
the handshake is anonymous. The test that matters is a tool call: ask Claude
Code to run `list-collections`, and expect the collection names, not
`Access Denied`.

When the token expires, calls fail with `401` and Claude Code reports the
connection as failed (it does not re-authenticate a server whose
`Authorization` header you configured). Re-run `claude mcp add` with a fresh
token. The other clients take the same header — see
[the table in `http.md`](./http.md#connecting-an-mcp-client-to-a-secured-server)
for VS Code, Cursor, Zed and `mcp-remote`.

## Configuring a Spring AI MCP Client

The Quick Start's `solr-mcp-client` is a *public* client driven by the password
grant — fine for `curl` and the MCP Inspector, wrong for an application. A
Spring AI app calling this server has no interactive user, so it should
authenticate as itself with the **client credentials** grant.

```
Spring AI client app          Keycloak                    Solr MCP Server
      │                          │                              │
      │── client_credentials ───►│                              │
      │◄──── JWT (aud=.../mcp) ──│                              │
      │                                                         │
      │── POST /mcp + Authorization: Bearer <jwt> ──────────────►│
      │                                        (JWKS validation) │
      │◄──────────────── tools/list │ tools/call ────────────────│
```

### 1. Register a confidential client in Keycloak

```bash
curl -s -X POST "$KC/admin/realms/solr-mcp/clients" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "{
        \"clientId\": \"spring-ai-app\",
        \"publicClient\": false,
        \"serviceAccountsEnabled\": true,
        \"standardFlowEnabled\": false,
        \"protocolMappers\": [{
          \"name\": \"mcp-audience\",
          \"protocol\": \"openid-connect\",
          \"protocolMapper\": \"oidc-audience-mapper\",
          \"config\": {
            \"included.custom.audience\": \"$MCP_AUDIENCE\",
            \"access.token.claim\": \"true\",
            \"id.token.claim\": \"false\"
          }
        }]
      }"
```

The audience mapper is **not** optional here either — a service-account token
without it is rejected with `The aud claim is not valid`, exactly like a user
token. The generated secret is at **Clients** → `spring-ai-app` →
**Credentials** in the console, or over the Admin API:

```bash
CLIENT_UUID=$(curl -s "$KC/admin/realms/solr-mcp/clients?clientId=spring-ai-app" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | jq -r '.[0].id')

CLIENT_SECRET=$(curl -s "$KC/admin/realms/solr-mcp/clients/$CLIENT_UUID/client-secret" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | jq -r '.value')
```

Requesting a token by hand — the same `client_credentials` grant the Spring
client will use — confirms the registration before any application code is
involved, and populates the `$TOKEN` that [step 4](#4-verify) checks:

```bash
TOKEN=$(curl -s -X POST "$KC/realms/solr-mcp/protocol/openid-connect/token" \
  -d grant_type=client_credentials \
  -d client_id=spring-ai-app \
  -d "client_secret=$CLIENT_SECRET" | jq -r .access_token)

jwt_payload "$TOKEN" | jq .aud
# [ "http://localhost:8080/mcp", "account" ]   (the compose-imported realm: "http://localhost:8080/mcp")
```

If `aud` lacks `http://localhost:8080/mcp`, the `protocolMappers` block above did not take —
re-check it before moving on, because the failure surfaces much later as a
`401` from the transport.

The token carries `solr:read` (`jwt_payload "$TOKEN" | jq -r .scope`), which is
enough for the read tools. If the application also indexes or administers, give
its service account the role and request the scope with `-d "scope=solr:write"`:

```bash
SA_ID=$(curl -s "$KC/admin/realms/solr-mcp/clients/$CLIENT_UUID/service-account-user" \
  -H "Authorization: Bearer $ADMIN_TOKEN" | jq -r .id)
curl -s -X POST "$KC/admin/realms/solr-mcp/users/$SA_ID/role-mappings/realm" \
  -H "Authorization: Bearer $ADMIN_TOKEN" -H "Content-Type: application/json" \
  -d "[$(curl -s "$KC/admin/realms/solr-mcp/roles/solr-writer" -H "Authorization: Bearer $ADMIN_TOKEN")]"
```

`$TOKEN` expires in 300 s by default and `$ADMIN_TOKEN` (master realm) in 60 s, and carrying
this `$TOKEN` as far as [step 4](#4-verify) will usually outlive it. An expired
token is rejected with the same `401` as a misconfigured one, so read the reason
before suspecting the mapper:

```bash
curl -s -i -H "Authorization: Bearer $TOKEN" http://localhost:8080/actuator/metrics \
  | grep -i www-authenticate
# ... error_description="... Jwt expired at ..."   -> just request a new token
```

### 2. Configure the transport

Add `spring-ai-starter-mcp-client` to the client application, then:

```properties
spring.ai.mcp.client.streamable-http.connections.solr.url=http://localhost:8080
spring.ai.mcp.client.streamable-http.connections.solr.endpoint=/mcp

spring.security.oauth2.client.registration.solr-mcp.provider=keycloak
spring.security.oauth2.client.registration.solr-mcp.client-id=spring-ai-app
spring.security.oauth2.client.registration.solr-mcp.client-secret=${KC_CLIENT_SECRET}
spring.security.oauth2.client.registration.solr-mcp.authorization-grant-type=client_credentials
# Only if the application indexes; add solr:admin the same way for the admin tools
spring.security.oauth2.client.registration.solr-mcp.scope=solr:write
spring.security.oauth2.client.provider.keycloak.issuer-uri=http://localhost:8180/realms/solr-mcp
```

Two things that bite:

- `endpoint` already defaults to `/mcp`, so `url` must be the bare origin.
  Setting `url=http://localhost:8080/mcp` produces requests to `/mcp/mcp`.
- The prefix is `spring.ai.mcp.client.streamable-http`, **not** the older
  `spring.ai.mcp.client.sse`. SSE is the deprecated transport; this server
  speaks Streamable HTTP.

### 3. Attach the bearer token

There is no property for a bearer token. The supported hook is an
`McpSyncHttpClientRequestCustomizer` bean —
`StreamableHttpHttpClientTransportAutoConfiguration` takes one as an
`ObjectProvider`, so simply declaring the bean wires it in.

```java
@Bean
OAuth2AuthorizedClientManager authorizedClientManager(
        ClientRegistrationRepository registrations,
        OAuth2AuthorizedClientService clients) {
    var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
    manager.setAuthorizedClientProvider(
            OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
    return manager;
}

@Bean
McpSyncHttpClientRequestCustomizer bearerTokenCustomizer(OAuth2AuthorizedClientManager manager) {
    return (builder, method, uri, body, context) -> {
        OAuth2AuthorizedClient client = manager.authorize(
                OAuth2AuthorizeRequest.withClientRegistrationId("solr-mcp")
                        .principal("spring-ai-app")
                        .build());
        builder.header("Authorization", "Bearer " + client.getAccessToken().getTokenValue());
    };
}
```

`AuthorizedClientServiceOAuth2AuthorizedClientManager` is the right manager for
a headless caller — the servlet-oriented `DefaultOAuth2AuthorizedClientManager`
expects an active `HttpServletRequest`. Calling `authorize(...)` per request
looks wasteful but is not: the manager caches the token and only re-fetches once
it is near expiry. Do not hand-roll a cache — Keycloak's default access-token
lifetime is 300s, and a naive cache without a refresh margin produces
intermittent 401s that are painful to diagnose.

If your Spring AI application is itself a resource server acting on behalf of an
end user, propagating that user's identity (via Keycloak token exchange) is what
the MCP authorization specification actually calls for, and preserves the
identity chain that client credentials collapses. That is a larger setup and is
not covered here.

### 4. Verify

A gated tool call is the end-to-end check — it exercises the token, the audience
claim and method security together:

```bash
curl -s -X POST http://localhost:8080/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","method":"tools/call","id":1,
       "params":{"name":"check-health","arguments":{"collection":"films"}}}'
```

A correctly configured client gets the tool result. Dropping the
`Authorization` header returns `{"content":[{"type":"text","text":"Access Denied\nAccess Denied"}],"isError":true}`
— that contrast is what confirms the gate is live rather than silently open.

> If you see `Access Denied` *with* a token, check that `$TOKEN` is actually
> populated and that `jwt_payload "$TOKEN" | jq -r .scope` lists `solr:read`
> before blaming the server. An unset variable sends the literal
> header `Bearer null`, which is indistinguishable from sending nothing — and
> `jq -r .access_token` writes the string `null` into the variable when the
> token request itself failed.

## User Management Options

Keycloak provides multiple ways to manage users beyond manual creation.

### Manual User Creation

As described above, create users via **Users** → **Add user** in the admin
console. Remember to set first and last name.

### Identity Brokering (GitHub, Google, etc.)

Allow users to authenticate via external identity providers. See [GitHub Identity Provider Setup](#github-identity-provider-setup) for a detailed example.

Supported providers include:
- GitHub
- Google
- Microsoft/Azure AD
- Facebook
- Twitter/X
- Any SAML 2.0 or OIDC provider

### Self-Registration

Allow users to create their own accounts:

1. Navigate to **Realm settings** → **Login** tab
2. Enable **User registration**
3. Optionally enable:
   - Email verification
   - Terms and conditions
   - reCAPTCHA

### REST API

Programmatically create users:

```bash
# Get admin token
TOKEN=$(curl -s -X POST "http://localhost:8180/realms/master/protocol/openid-connect/token" \
  -d "client_id=admin-cli" \
  -d "username=admin" \
  -d "password=admin" \
  -d "grant_type=password" | jq -r '.access_token')

# Create user
curl -X POST "http://localhost:8180/admin/realms/solr-mcp/users" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "username": "newuser",
    "email": "newuser@example.com",
    "firstName": "New",
    "lastName": "User",
    "enabled": true,
    "emailVerified": true,
    "credentials": [{
      "type": "password",
      "value": "temppassword",
      "temporary": true
    }]
  }'
```

> `"temporary": true` is the right default when provisioning a real user — it forces a
> password change on first login. It also attaches an `UPDATE_PASSWORD` required action,
> so this account cannot obtain a token via the password grant until that is resolved
> through the browser login flow. Use `"temporary": false` for accounts you intend to
> drive from scripts or tests, and populate `firstName`/`lastName` for the same reason.

### JSON Import

Bulk import users during realm setup:

```json
{
  "realm": "solr-mcp",
  "users": [
    {
      "username": "user1",
      "email": "user1@example.com",
      "firstName": "User",
      "lastName": "One",
      "enabled": true,
      "credentials": [{"type": "password", "value": "pass123"}],
      "realmRoles": ["solr-writer"]
    },
    {
      "username": "user2",
      "email": "user2@example.com",
      "firstName": "User",
      "lastName": "Two",
      "enabled": true,
      "credentials": [{"type": "password", "value": "pass456"}],
      "realmRoles": ["solr-writer", "solr-admin"]
    }
  ]
}
```

This fragment adds users only. The realm also needs the `solr:*` client scopes
and their role mappings, as in `keycloak/solr-mcp-realm.json`; `solr-writer` and
`solr-admin` grant nothing without them, and Keycloak creates an unknown role on
import without complaint.

Import via CLI:

```bash
/opt/keycloak/bin/kc.sh import --file realm-export.json
```

### Custom User Storage SPI

For databases or custom backends, implement Keycloak's User Storage SPI to authenticate against your existing user database without migration.

## GitHub Identity Provider Setup

### Step 1: Create GitHub OAuth App

1. Go to GitHub → **Settings** → **Developer settings** → **OAuth Apps** → **New OAuth App**

   Direct link: https://github.com/settings/applications/new

2. Fill in the form:

| Field | Value |
|-------|-------|
| Application name | `Solr MCP Server` |
| Homepage URL | `http://localhost:8180` |
| Authorization callback URL | `http://localhost:8180/realms/solr-mcp/broker/github/endpoint` |

> **Note:** The callback URL format is: `https://<keycloak-host>/realms/<realm-name>/broker/github/endpoint`

3. Click **Register application**
4. Note the **Client ID** and generate a **Client Secret**

### Step 2: Configure Keycloak

1. Log into Keycloak Admin Console
2. Select your realm (`solr-mcp`)
3. Navigate to **Identity Providers** → **Add provider** → **GitHub**
4. Configure:

| Field | Value |
|-------|-------|
| Client ID | `<from GitHub>` |
| Client Secret | `<from GitHub>` |
| Default Scopes | `user:email` (optional) |

5. Click **Save**

### Step 3: Test GitHub Login

1. Open: `http://localhost:8180/realms/solr-mcp/account`
2. Click the **GitHub** button
3. Authorize on GitHub
4. You're logged into Keycloak with your GitHub account

### Optional: Map GitHub Data

Add mappers to import GitHub profile data:

1. Navigate to **Identity Providers** → **GitHub** → **Mappers**
2. Click **Add mapper**
3. Example configurations:

| Name | Mapper Type | Claim | User Attribute |
|------|-------------|-------|----------------|
| GitHub Username | Attribute Importer | `login` | `github_username` |
| GitHub Avatar | Attribute Importer | `avatar_url` | `avatar` |
| GitHub Email | Attribute Importer | `email` | `email` |

### Optional: Auto-Assign Roles

Automatically assign roles to GitHub users:

1. Navigate to **Identity Providers** → **GitHub** → **Mappers**
2. Click **Add mapper**
3. Configure:
   - Mapper Type: `Hardcoded Role`
   - Role: Select a role (e.g., `solr-writer`)

## Scoped Access Control and Realm Roles

The MCP server enforces fine-grained authorization using three distinct scopes: `solr:read`, `solr:write`, and `solr:admin`.

### Option A: Keycloak Client Scopes (Recommended)

The shipped realm (`keycloak/solr-mcp-realm.json`) defines `solr:read`, `solr:write`, and `solr:admin` as `openid-connect` client scopes. `solr:read` is a default client scope, so every token carries it. `solr:write` and `solr:admin` are *optional*: they only appear in a token when the client asks for them with the `scope` parameter (for example `scope=solr:read solr:admin`), **and** the user holds the matching realm role.

| Scope | Granted when | Realm role required |
|---|---|---|
| `solr:read` | always (default client scope) | none |
| `solr:write` | requested **and** user has the role | `solr-writer` |
| `solr:admin` | requested **and** user has the role | `solr-admin` |

The role requirement is what makes this a per-user control. An optional client scope on its own only limits what the *client* asks for: Keycloak grants a client scope with no role scope mappings to any user who requests it, so without the mappings any user who can log in to the public `solr-mcp-client` could mint a `solr:admin` token. The realm therefore maps `solr:write` to `solr-writer` and `solr:admin` to `solr-admin` (`scopeMappings`), and Keycloak leaves the scope out of the token for users who hold neither role. When you set the scopes up in your own realm, add the same mappings: **Client scopes → `solr:admin` → Scope → Assign role**.

In the shipped realm the `solr-mcp-service` service account holds both roles, and `testuser` holds neither, so `testuser` tokens are read-only. To let a user index or administer, assign the role (**Users → testuser → Role mapping → Assign role**) and request the scope.

Keycloak emits the granted scopes into the standard `scope` claim:
```json
{
  "scope": "solr:read solr:admin"
}
```

> The realm also defines the `basic` client scope, which carries the `sub` claim. Keycloak only creates its built-in scopes (`basic`, `profile`, `email`, ...) automatically when a realm import has no `clientScopes` array, so a realm that declares its own scopes must declare `basic` too or tokens come out without a subject.

The server's default authorities expression reads the `scope` claim (falling back to `scp`) and maps each entry to `SCOPE_solr:read`, `SCOPE_solr:write`, and `SCOPE_solr:admin`, the same mapping as Spring Security's `JwtGrantedAuthoritiesConverter`. No custom converter code is required, and `OAUTH2_AUTHORITIES_CLAIM_EXPRESSION` can stay unset.

### Option B: Keycloak Realm Roles (`realm_access.roles`)

If your organization manages permissions using Keycloak realm roles rather than client scopes, create realm roles named `solr:read`, `solr:write`, and `solr:admin` in Keycloak and assign them to users or groups.

Tokens from the shipped `keycloak/solr-mcp-realm.json` carry no `realm_access` claim: the realm declares its own client scopes, so Keycloak does not create its built-in `roles` scope, which is what emits it. To use this option with that realm, add a client scope with a **User Realm Role** mapper (token claim name `realm_access.roles`, multivalued, added to the access token) and make it a default scope of the client.

Keycloak places realm roles in the nested `realm_access.roles` claim:
```json
{
  "realm_access": {
    "roles": ["solr:read", "solr:write"]
  }
}
```

Set the expression through `OAUTH2_AUTHORITIES_CLAIM_EXPRESSION`, which the shipped `application-http.properties` binds to `spring.security.oauth2.resourceserver.jwt.authorities-claim-expressions[0]`:

```bash
export OAUTH2_AUTHORITIES_CLAIM_EXPRESSION="[realm_access][roles]"
```

A value set in `application.properties` does not take effect: the profile-specific `application-http.properties` sets the same key and wins.

Spring Security evaluates the expression against the JWT and produces the required `SCOPE_solr:read` and `SCOPE_solr:write` authorities automatically, with no custom Java converter beans required.

> **Note on authority prefix:** Do not customize `authority-prefix` (leave it at default). The server's method security annotations explicitly match `SCOPE_`.

> **Do not copy an older filter-chain snippet over the shipped one.** The
> current chain in `HttpSecurityConfiguration` authenticates `/actuator/**`
> (only `/actuator/health` is anonymous) and sets `resourcePath("/mcp")` plus
> `validateAudienceClaim(true)`. Replacing it with a version that permits all
> actuator paths exposes `loggers`, `sbom` and `metrics`
> anonymously, and dropping `validateAudienceClaim` reintroduces
> [CWE-345](https://cwe.mitre.org/data/definitions/345.html). See
> [`http.md`](./http.md#1-filter-chain-httpsecurityconfiguration) for the
> authoritative version.

## Troubleshooting

### `bootRun` exits with code 1 and prints nothing

This is the most common failure. HTTP mode logs to the console through the
`http` profile's appender in `logback-spring.xml`, so the real exception is
normally in the Gradle output just above the summary:

```
> Task :bootRun FAILED
Execution failed for task ':bootRun'.
> Process 'command '.../bin/java'' finished with non-zero exit value 1
```

If there is genuinely no application output, something has disabled logging
(for example a stray `logback.xml` on the classpath, which
`LoggingConfigurationTest` guards against); check that first.

The usual cause is that the realm does not exist yet:

```
Error creating bean with name 'securityFilterChain' ...
  Unable to resolve the Configuration with the provided Issuer of
  "http://localhost:8180/realms/solr-mcp"
```

Fix by confirming the realm resolves before starting the server:

```bash
curl -sf http://localhost:8180/realms/solr-mcp/.well-known/openid-configuration >/dev/null \
  && echo OK || echo "realm missing or Keycloak not ready"
```

### Common Issues

**"Invalid token" or 401 Unauthorized:**

- Read the `WWW-Authenticate` response header — it names the exact failure
  (`The aud claim is not valid`, expired, bad signature, ...)
- Verify `OAUTH2_ISSUER_URI` matches your Keycloak realm URL exactly
- Check that the token hasn't expired (default lifetime is 300s)
- Ensure Keycloak is accessible from the MCP server

**401 with `"The aud claim is not valid"`:**

- The Audience protocol mapper is missing or misconfigured. See
  [Configuring the Audience Claim](#configuring-the-audience-claim)
- The mapper's **Included Custom Audience** must equal the value returned by
  `curl -s http://localhost:8080/.well-known/oauth-protected-resource/mcp | jq -r .resource`

**`{"error":"invalid_grant","error_description":"Account is not fully set up"}`:**

The account is not in a state Keycloak will issue a token for. The password grant has
no browser leg, so there is nowhere to render the "complete your profile" or "update
your password" page — Keycloak rejects the whole grant instead of prompting. The same
account signs in fine through a browser flow, which is why this looks like it only
breaks `curl`.

Two different causes produce this identical message:

1. **A required user-profile field is blank**: **first name**, **last name** or
   **email**, all of which are `required` in Keycloak's default user profile. This
   cause never shows up in the user's **Required user actions**: Keycloak checks the
   profile at each login instead. Fill them in under
   **Users** → select user → **Details**.
2. **The account has a pending required action** — most often `UPDATE_PASSWORD`, added
   automatically whenever a password is set with **Temporary** ON.

Check both at once:

```bash
ADMIN=$(curl -s -X POST "http://localhost:8180/realms/master/protocol/openid-connect/token" \
  -d "client_id=admin-cli" -d "username=admin" -d "password=admin" \
  -d "grant_type=password" | jq -r '.access_token')

curl -s -H "Authorization: Bearer $ADMIN" \
  "http://localhost:8180/admin/realms/solr-mcp/users?username=testuser&exact=true" \
  | jq -c '.[] | {username, firstName, lastName, emailVerified, requiredActions}'
```

A ready-to-use account has both names populated and an empty `requiredActions`:

```json
{"username":"testuser","firstName":"Test","lastName":"User","emailVerified":true,"requiredActions":[]}
```

Required actions and what they mean:

| Required action | Usual cause | Fix |
|-----------------|-------------|-----|
| `UPDATE_PASSWORD` | Password was set with **Temporary** ON | Re-set the password with **Temporary** OFF |
| `VERIFY_EMAIL` | Realm has email verification enabled | Set **Email verified** ON for the user |
| `UPDATE_PROFILE` | Set by an admin under **Required user actions** | Remove it, or complete it in the browser |
| `CONFIGURE_TOTP` | OTP required by the realm or a policy | Enroll OTP via the browser flow, or drop the requirement |

Clear pending actions from the console (**Users** → select user → **Details** →
**Required user actions** → remove → **Save**), or over the REST API:

```bash
USER_ID=$(curl -s -H "Authorization: Bearer $ADMIN" \
  "http://localhost:8180/admin/realms/solr-mcp/users?username=testuser&exact=true" | jq -r '.[0].id')

curl -X PUT "http://localhost:8180/admin/realms/solr-mcp/users/$USER_ID" \
  -H "Authorization: Bearer $ADMIN" -H "Content-Type: application/json" \
  -d '{"requiredActions":[]}'
```

Clearing an action does not change the password — the credential you already set stays
valid. Do this for test accounts only; real users should resolve the action through the
browser login flow.

**A tool call returns `"Access Denied"` instead of 401:**

Expected when no token is sent. `/mcp` is permitted at the HTTP layer and
authorization is enforced per tool by `@PreAuthorize`, so an anonymous `tools/call`
comes back as an ordinary tool result with `isError: true`, not a JSON-RPC
error and not an HTTP 401. An
anonymous `tools/list` succeeding is also expected.

**`unauthorized_client` or `Client not allowed for direct access grants`:**

- Enable **Direct access grants** on `solr-mcp-client`. Clients created through
  the Admin REST API without a `protocol` field have it off by default

**"Unable to resolve issuer":**

- Keycloak must be running and accessible
- Check the issuer URL: `http://localhost:8180/realms/solr-mcp/.well-known/openid-configuration`

**CORS errors with MCP Inspector:**

- Ensure Web origins are configured in your Keycloak client
- Add `http://localhost:6274` to Web origins
- The server's own allowlist is `MCP_CORS_ALLOWED_ORIGINS` (defaults to
  `http://localhost:6274,http://127.0.0.1:6274`)

**Token doesn't contain roles:**

- A realm that declares its own `clientScopes`, such as the shipped
  `keycloak/solr-mcp-realm.json`, has no built-in `roles` scope, and that scope
  is what emits `realm_access`. Add a client scope with a **User Realm Role**
  mapper (token claim name `realm_access.roles`, multivalued, added to the access
  token) and make it a default scope of the client

- Verify the user has roles assigned in Keycloak
- Check the token contents at https://jwt.io
- Ensure you're reading the correct claim path (`realm_access.roles`)

### Useful Commands

**Inspect a JWT token:**

```bash
# Decode token (without verification). Handles unpadded base64url correctly —
# see "Configuring the Audience Claim" for why `base64 -d` alone does not.
jwt_payload() {
  python3 -c "import sys,base64,json;p=sys.argv[1].split('.')[1];p+='='*(-len(p)%4);\
print(json.dumps(json.loads(base64.urlsafe_b64decode(p))))" "$1"
}
jwt_payload "$TOKEN" | jq
```

**Check the audience claim specifically:**

```bash
jwt_payload "$TOKEN" | jq .aud
```

**Check Keycloak OpenID configuration:**

```bash
curl http://localhost:8180/realms/solr-mcp/.well-known/openid-configuration | jq
```

**Check what resource URI the MCP server expects:**

```bash
curl -s http://localhost:8080/.well-known/oauth-protected-resource/mcp | jq
```

**Check whether an account can obtain a token:**

```bash
curl -s -H "Authorization: Bearer $ADMIN" \
  "http://localhost:8180/admin/realms/solr-mcp/users?username=testuser&exact=true" \
  | jq -c '.[] | {firstName, lastName, requiredActions}'
# names populated + requiredActions [] = good to go
```

**View Keycloak logs:**

```bash
docker logs -f keycloak
```

## References

- [Keycloak Documentation](https://www.keycloak.org/documentation)
- [Spring Security OAuth2 Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/index.html)
- [MCP Specification](https://spec.modelcontextprotocol.io/)
- [Solr MCP HTTP security model](./http.md)
