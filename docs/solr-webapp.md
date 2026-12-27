# Running inside Solr (WAR)

> **Prototype.** This is under discussion in [#346](https://github.com/apache/solr-mcp/issues/346) and
> is not part of a release.

The server can run as a web application inside Solr's own Jetty, so there is no second service to
start. It needs Solr 10 and Java 21 or later. Solr itself is not changed: you add three files and start
it with one extra option. MCP stays off without that option.

```
Solr's Jetty (one JVM, port 8983)
  /solr      Solr
  /solr-mcp  the MCP server  --HTTP-->  /solr
```

The WAR serves MCP over HTTP only. For STDIO, use the [standalone server](../README.md#quick-start).

> **Solr's login does not protect the MCP server.** Solr's authentication covers `/solr` and not
> `/solr-mcp`. By default every MCP caller reaches Solr with the one account you configure for the WAR.
> To use each caller's own login, see
> [Pass the caller's BasicAuth to Solr](#pass-the-callers-basicauth-to-solr).

## Build the WAR

```bash
./gradlew solrWar
```

The result is `build/libs/solr-mcp-<version>.war`.

## Try it with Docker

Run this from the root of the repository:

```bash
docker run --rm --name solr-mcp-war -p 127.0.0.1:8983:8983 -e HTTP_SECURITY_ENABLED=false \
  -v "$PWD/build/libs/solr-mcp-1.0.0-SNAPSHOT.war:/opt/solr/server/solr-mcp/solr-mcp.war:ro" \
  -v "$PWD/src/war/jetty/modules/mcp.mod:/opt/solr/server/modules/mcp.mod:ro" \
  -v "$PWD/src/war/jetty/etc/jetty-mcp.xml:/opt/solr/server/etc/jetty-mcp.xml:ro" \
  solr:10.1.0 solr-foreground --jettyconfig "--module=mcp"
```

This one container runs **both Solr and the MCP server**, in the same JVM. The image is the regular
`solr:10.1.0`, and Solr starts as usual, with its Admin UI on <http://localhost:8983/solr/>. The other
options add the MCP server to it:

- The three `-v` options put the WAR and the two Jetty files into the image's Solr directory, read-only.
- `--module=mcp` tells Solr's Jetty to load `mcp.mod`. That file points to `jetty-mcp.xml`, which deploys
  the WAR at `/solr-mcp`, next to Solr at `/solr`.
- The MCP server calls Solr over HTTP at `127.0.0.1:8983`, inside the container.

You do not need the Solr from `compose.yaml`. The container starts without collections, so create one with
the `create-collection` tool.

`HTTP_SECURITY_ENABLED=false` turns off every MCP access check. Use it only for a trial on your own
machine. If port 8983 is taken, for example by the Solr in `compose.yaml`, use
`-p 127.0.0.1:18983:8983` and port 18983 below.

Ctrl+C stops Solr and deletes the container with its collections.

## Install it in a Solr you run

The two Jetty files are also inside the WAR. From the Solr directory, with `WAR` set to the path of the
WAR:

```bash
mkdir -p server/solr-mcp
cp "$WAR" server/solr-mcp/solr-mcp.war
unzip -j "$WAR" META-INF/jetty/modules/mcp.mod -d server/modules
unzip -j "$WAR" META-INF/jetty/etc/jetty-mcp.xml -d server/etc

HTTP_SECURITY_ENABLED=false bin/solr start --jettyconfig "--module=mcp"
```

Keep the WAR under `server/`. On Java 21 Solr runs with a security manager that blocks other places.
In SolrCloud, install the files on each node that should serve MCP.

To enable it permanently, set `ADDITIONAL_JETTY_CONFIG=--module=mcp` in Solr's environment instead of
passing the option.

To remove the MCP server, start Solr without the option and delete the three files.

## Connect a client

Check that the server is up:

```bash
curl http://localhost:8983/solr-mcp/actuator/health
```

The answer contains `"status":"UP"`. Then add the server, for example to Claude Code:

```bash
claude mcp add --transport http solr-war http://localhost:8983/solr-mcp/mcp
```

Other clients are set up as in the [client guides](clients/), with this URL.

## Settings

Set these as environment variables for Solr:

| Variable | Meaning | Default |
|---|---|---|
| `MCP_SOLR_URL` | Solr to connect to | `http://127.0.0.1:<Solr's port>/solr/` |
| `MCP_SOLR_USERNAME`, `MCP_SOLR_PASSWORD` | Solr account for all MCP callers | none |
| `MCP_SOLR_AUTH_MODE` | Pass the caller's BasicAuth to Solr: `basic` or `basic-optional`. See [below](#pass-the-callers-basicauth-to-solr) | none, the account above is used |
| `HTTP_SECURITY_ENABLED` | OAuth2 and scope checks | `true` |
| `OAUTH2_ISSUER_URI` | OAuth2 issuer | none |

`SOLR_URL`, `SOLR_USERNAME` and `SOLR_PASSWORD` have no effect here, because Solr reads `SOLR_*`
variables for itself.

If Solr uses TLS, set `MCP_SOLR_URL` to its `https` address and use a host name that its certificate
covers. The WAR uses the trust store configured for Solr. Set `MCP_SOLR_URL` also if Solr does not
listen on `127.0.0.1`.

## Security

- MCP security is on by default. Until you set `OAUTH2_ISSUER_URI`, every tool call is denied. The setup
  is the one for the [HTTP model](security/http.md), but the token's audience must be the WAR's URL,
  for example `http://localhost:8983/solr-mcp/mcp`.
- If Solr requires a login, give the WAR an account with only the permissions MCP callers should have.
- Only the MCP and health endpoints are exposed, and no telemetry is exported.

## Pass the caller's BasicAuth to Solr

With `MCP_SOLR_AUTH_MODE` set, the WAR calls Solr with the caller's BasicAuth credentials and has no account
of its own. Solr then decides what each user may do, and there are no users, roles or OAuth2 to set up for MCP.

| Mode | Caller sends no credentials |
|---|---|
| `basic` | Refused with `401` |
| `basic-optional` | Solr is called without credentials. A Solr without a login answers, a Solr with one denies the call |

```bash
MCP_SOLR_AUTH_MODE=basic-optional bin/solr start --jettyconfig "--module=mcp"
```

Clients need a fixed header, for example Claude Code:

```bash
claude mcp add --transport http solr-war http://localhost:8983/solr-mcp/mcp \
  --header "Authorization: Basic $(printf '%s' 'user:password' | base64)"
```

- The assistant gets all rights of the user it logs in as. Give it a Solr user with only the rights it needs.
- The MCP scopes `solr:read`, `solr:write` and `solr:admin` do not limit anything in this mode.
- Bearer tokens are refused: MCP forbids passing them on.
- The WAR does not check the password. If it is wrong, Solr denies the call and the tool returns an error.
- The WAR does not start if `MCP_SOLR_USERNAME` or `HTTP_SECURITY_ENABLED=false` is set too, or if the mode
  is unknown.
- Use TLS, because the header contains the password.

### Try it yourself

This walkthrough runs Solr 10.1 with two users and shows that each one gets only their own Solr rights over MCP.

You need Docker, `curl`, JDK 25, and a free port 8983. Run everything from the root of the
repository, in the same terminal, because step 3 defines a shell function. The users and passwords are for this
trial only.

| User | Password | Rights in Solr |
|---|---|---|
| `admin` | `adminpw` | Everything |
| `alice` | `alicepw` | Only the collection `public` |

**1. Build the WAR**

```bash
./gradlew solrWar
```

**2. Start Solr with the WAR**

`basic-optional` lets Solr decide about calls without credentials.

```bash
docker run -d --rm --name solr-mcp-basic -p 127.0.0.1:8983:8983 -e MCP_SOLR_AUTH_MODE=basic-optional \
  -v "$PWD/build/libs/solr-mcp-1.0.0-SNAPSHOT.war:/opt/solr/server/solr-mcp/solr-mcp.war:ro" \
  -v "$PWD/src/war/jetty/modules/mcp.mod:/opt/solr/server/modules/mcp.mod:ro" \
  -v "$PWD/src/war/jetty/etc/jetty-mcp.xml:/opt/solr/server/etc/jetty-mcp.xml:ro" \
  solr:10.1.0 solr-foreground --jettyconfig "--module=mcp"

until curl -sf http://localhost:8983/solr-mcp/actuator/health; do sleep 2; done
```

It is ready when it prints a line with `"status":"UP"`.

**3. Create two collections and a helper**

```bash
curl -s "http://localhost:8983/solr/admin/collections?action=CREATE&name=public&numShards=1"
curl -s "http://localhost:8983/solr/admin/collections?action=CREATE&name=secret&numShards=1"

# mcp TOOL ARGUMENTS [curl options]: calls a tool of the MCP server
mcp() {
  tool=$1 arguments=$2
  shift 2
  curl -s -w '\nHTTP %{http_code}\n' "$@" http://localhost:8983/solr-mcp/mcp \
    -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
    -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"'"$tool"'","arguments":'"$arguments"'}}'
}
```

**4. Call MCP while Solr has no login**

```bash
mcp search '{"collection":"secret","query":"*:*"}'
```

The answer has `"isError":false`: MCP is as open as `/solr` is.

**5. Turn on Solr's login**

```bash
docker cp src/test/resources/solr-war/basic-auth-security.json solr-mcp-basic:/tmp/security.json
docker exec solr-mcp-basic solr zk cp file:/tmp/security.json zk:/security.json -z localhost:9983

until [ "$(curl -s -o /dev/null -w '%{http_code}' 'http://localhost:8983/solr/public/select?q=*:*')" = 401 ]; do sleep 1; done
```

Only Solr changed. The WAR was not restarted or told about the users.

**6. Call MCP as each user**

```bash
mcp search '{"collection":"public","query":"*:*"}' -u alice:alicepw
mcp search '{"collection":"secret","query":"*:*"}' -u alice:alicepw
mcp create-collection '{"name":"alices"}' -u alice:alicepw
mcp search '{"collection":"secret","query":"*:*"}' -u admin:adminpw
mcp create-collection '{"name":"admins"}' -u admin:adminpw
mcp search '{"collection":"public","query":"*:*"}' -u alice:wrong
mcp search '{"collection":"public","query":"*:*"}'
mcp search '{"collection":"public","query":"*:*"}' -H 'Authorization: Bearer token'
```

| Call | Expected |
|---|---|
| `alice` searches `public` | `HTTP 200`, `"isError":false` |
| `alice` searches `secret` | `HTTP 200`, `"isError":true`, `Solr denied access` |
| `alice` creates a collection | `HTTP 200`, `"isError":true`, `Solr denied access` |
| `admin` searches `secret` | `HTTP 200`, `"isError":false` |
| `admin` creates a collection | `HTTP 200`, `"isError":false` |
| Wrong password | `HTTP 200`, `"isError":true`, `Solr denied access` |
| No credentials | `HTTP 200`, `"isError":true`, `Solr denied access` |
| Bearer token | `HTTP 401`, no body |

A refusal by Solr is `HTTP 200` because the MCP call itself worked and the tool reports the error.

**7. Connect an assistant as `alice`** (optional, here Claude Code)

```bash
claude mcp add --transport http solr-war http://localhost:8983/solr-mcp/mcp \
  --header "Authorization: Basic $(printf '%s' 'alice:alicepw' | base64)"
```

Ask it to search `public` and then `secret`. The second search is denied. `claude mcp remove solr-war` removes the
server again.

**8. Require credentials**

Restart with `basic` instead of `basic-optional`. A call without credentials now stops at the WAR:

```bash
docker stop solr-mcp-basic

docker run -d --rm --name solr-mcp-basic -p 127.0.0.1:8983:8983 -e MCP_SOLR_AUTH_MODE=basic \
  -v "$PWD/build/libs/solr-mcp-1.0.0-SNAPSHOT.war:/opt/solr/server/solr-mcp/solr-mcp.war:ro" \
  -v "$PWD/src/war/jetty/modules/mcp.mod:/opt/solr/server/modules/mcp.mod:ro" \
  -v "$PWD/src/war/jetty/etc/jetty-mcp.xml:/opt/solr/server/etc/jetty-mcp.xml:ro" \
  solr:10.1.0 solr-foreground --jettyconfig "--module=mcp"

until curl -sf http://localhost:8983/solr-mcp/actuator/health; do sleep 2; done

mcp list-collections '{}' -i
```

The answer is `HTTP/1.1 401 Unauthorized` with `WWW-Authenticate: Basic realm="solr"`.

**9. Clean up**

```bash
docker stop solr-mcp-basic
```

This also deletes the container and its collections.

The same checks run as a test, together with 200 parallel calls by both users:

```bash
./gradlew dockerIntegrationTest --tests '*SolrWarBasicAuthIntegrationTest'
```

## Troubleshooting

| Symptom | Cause |
|---|---|
| `/solr-mcp/...` answers `404` | Solr was started without `--jettyconfig "--module=mcp"` |
| `/solr-mcp/...` answers `503` | The MCP server failed to start, for example because of an invalid `MCP_SOLR_URL`. Solr keeps running |
| Tool calls answer `Access Denied` | MCP security is on and the call has no valid token |

The MCP server logs to Solr's standard output: `docker logs`, or `server/logs/solr-<port>-console.log`
after `bin/solr start`. It does not write to `solr.log`.

## What this needs from Solr

**To run it: nothing.** An unmodified Solr 10 works. It was tested on 10.0, 10.1 and a 10.2 development
build from December 2026. The WAR relies on these parts of Solr, so a change to them could
break it:

| Part of Solr | Used for |
|---|---|
| Java 21 or later | The WAR is Java 21 bytecode |
| Jetty's EE10 web application support, `jetty-ee10-webapp` | Running the WAR |
| `--jettyconfig`, or `ADDITIONAL_JETTY_CONFIG` | Turning the module on |
| The handler named `Contexts` in `server/etc/jetty.xml` | Adding `/solr-mcp` next to `/solr` |
| The property `solr.port.listen` | Finding Solr's port |
| The directory `server/solr-webapp/webapp/WEB-INF/lib` | Hiding Solr's libraries from the WAR |

Solr does not need Jetty's annotations module or any other library.

**To ship it with Solr**, so that users only set a flag, `apache/solr` would need to:

1. **Include the three files** in the distribution: the released WAR as a build dependency, `mcp.mod` and
   `jetty-mcp.xml`. The WAR is about 43 MB, so it probably belongs in the full distribution and not in the
   slim one.
2. **Add a flag** to `bin/solr` and `bin/solr.cmd`. Solr turns on its new Admin UI module in the same way.
   The name is a suggestion:

   ```bash
   if [ "${SOLR_MCP_ENABLED:-false}" == "true" ]; then
     SOLR_JETTY_CONFIG+=("--module=mcp")
   fi
   ```

   This change was tried on Solr 10.1.
3. **Cover the bundled libraries** in Solr's `LICENSE` and `NOTICE`.
4. **Add a test** that starts Solr with the flag and calls a tool, and a page in the Reference Guide.
5. **Choose the WAR version** for each Solr release, and update it when a bundled library has a security
   fix.

The flag alone is not enough today: MCP security is on by default, so tool calls are denied until an
operator configures OAuth2 or turns security off. The next section compares the options.

## Who the caller is to Solr

This is an open design question. The options were tried on Solr 10.1 with one node, the collections
`public` and `secret`, and users with different rights to them. Only option 3 with a Solr login was not
run; its result follows from the shared account. The WAR on this
branch has options 1 to 5. Option 6 comes from a separate prototype.

| Option | Solr without a login | Solr with a login |
|---|---|---|
| 1. No MCP security, no Solr account | Works | Every call is denied by Solr |
| 2. No MCP security, shared Solr account | Works | **Unsafe:** an anonymous caller read `secret` and created a collection |
| 3. OAuth2 for MCP, shared Solr account | MCP is protected, but the same caller can use `/solr` directly | Works, but every user has the shared account's rights in Solr |
| 4. BasicAuth required and forwarded | Not useful | Solr allowed and denied each user correctly |
| 5. BasicAuth forwarded if sent ("Solr decides") | Works | As option 4; a call without credentials is denied by Solr |
| 6. OAuth2 for MCP, token exchanged for a Solr token | Not useful | Solr allowed and denied each user correctly |

In options 4 to 6 the WAR has no Solr account of its own. In 200 parallel calls from an allowed and a
denied user, no call got the other user's rights.

Security concerns:

- **Option 1** adds no access that `/solr` does not already give. Anyone who can reach the port can use the
  tools, including those that write. Requests from web pages on other sites are refused.
- **Option 2** bypasses Solr's login. The server should refuse this combination in the WAR.
- **Options 4 and 5** hand users' Solr passwords to the MCP client and the WAR, so clients need TLS. The WAR
  must never log them. Solr checks the password on every call.
- **Option 6** needs a client secret that can turn any caller token it receives into a Solr token. Solr must
  check the token's audience. A Solr token stays valid until it expires, even after the user logs out.
- **All options:** Solr's `SOLR_IP_ALLOWLIST` also covers `/solr-mcp`, because it applies to the whole
  Jetty server.

### Is it in line with the MCP specification?

Checked against revision [2026-07-28](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization):

| Option | In line? |
|---|---|
| No MCP security | Yes. Authorization is optional |
| BasicAuth forwarded | Allowed, but not the standard flow. HTTP servers "SHOULD" use the OAuth flow; clients and servers "MAY negotiate their own custom authentication". Clients must be able to send a fixed header |
| The caller's bearer token forwarded unchanged | **No.** The server "MUST NOT pass through the token it received from the MCP client". The prototype refuses bearer tokens in options 4 and 5 |
| Token exchange ([RFC 8693](https://www.rfc-editor.org/rfc/rfc8693)) | **Yes.** The specification requires "a separate token, issued by the upstream authorization server", but does not name a way to get it. Token exchange is one |

In the token exchange test, Keycloak 26.2 issued a token with audience `solr` for the same user. The MCP
server refused a token that was not issued for it, and Solr refused the caller's original token.

### Recommendation

For a WAR shipped with Solr, use **option 5** as the default. One flag is then enough, with or without
BasicAuth in Solr, and permissions are managed only in Solr. Add **option 6** later for a Solr that uses JWT.
The standalone server keeps OAuth2 as its default, because it is a separate service.

Not tested: several Solr nodes, and identity providers other than Keycloak.

### Recommended way to ship it

1. Release the standalone server first, unchanged.
2. Implement option 5 and publish the WAR with a later `solr-mcp` release, as an optional download.
3. After that, propose including it in the full Solr distribution, off by default, in a minor release of
   Solr 10. This is a decision for the Solr PMC.

The code stays in `apache/solr-mcp`, and Solr only consumes the released WAR.
