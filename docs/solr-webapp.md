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
> `/solr-mcp`. Every MCP caller reaches Solr with the one account you configure for the WAR. Read
> [Security](#security) before you let others connect.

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
run; its result follows from the shared account. The WAR on this branch has options 1 to 3. Options 4 to 6 come from a separate prototype.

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
