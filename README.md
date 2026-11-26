[![Project Status: Incubating](https://img.shields.io/badge/status-incubating-yellow.svg)](https://github.com/apache/solr-mcp)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=alert_status)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Security Rating](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=security_rating)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Reliability Rating](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=reliability_rating)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Maintainability Rating](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=sqale_rating)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Bugs](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=bugs)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Vulnerabilities](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=vulnerabilities)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Code Smells](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=code_smells)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Lines of Code](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=ncloc)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)
[![Duplicated Lines (%)](https://sonarcloud.io/api/project_badges/measure?project=apache_solr-mcp&metric=duplicated_lines_density)](https://sonarcloud.io/project/overview?id=apache_solr-mcp)

# Solr MCP Server

Search, index, and manage [Apache Solr](https://solr.apache.org/) collections using **natural language** — no need to hand-craft Solr queries, build filter expressions, or memorize the admin API.

Instead of writing:

```
q=title:"star wars" AND genre_s:"sci-fi"&fq=year_i:[2000 TO *]&facet=true&facet.field=genre_s&sort=score desc&rows=10
```

Just ask your AI assistant:

> *"Find sci-fi movies with 'star wars' in the title released after 2000, show me the genre breakdown, and sort by relevance."*

This Spring AI [Model Context Protocol (MCP)](https://modelcontextprotocol.io/) server exposes Solr operations as tools that any MCP-compatible AI client (Claude Desktop, Claude Code, Codex, ChatGPT, VS Code/Copilot, Cursor, JetBrains, Zed) can invoke.

## Quick start

**Prerequisites:** Java 25+, [Docker](https://docs.docker.com/get-docker/) and Docker Compose, Git.

**Compatibility:** works with Apache Solr **9.4–10** (the test suite runs against 9.9 by default — see [Solr version compatibility](dev-docs/DEVELOPMENT.md#solr-version-compatibility)).

#### 1. Start Solr with sample data

```bash
git clone https://github.com/apache/solr-mcp.git
cd solr-mcp
docker compose up -d
```

This starts Solr in SolrCloud mode with two sample collections: **films** (1,100+ movies) and **books** (empty, ready for indexing). Wait ~30 seconds, then verify at <http://localhost:8983/solr/>.

#### 2. Build the server

```bash
./gradlew build
```

This produces `build/libs/solr-mcp-1.0.0-SNAPSHOT.jar`.

#### 3. Connect your AI client

Add the server to your MCP client. For **Claude Desktop**, edit
`~/Library/Application Support/Claude/claude_desktop_config.json` (macOS) or
`%APPDATA%\Claude\claude_desktop_config.json` (Windows), then restart Claude:

```json
{
  "mcpServers": {
    "solr-mcp": {
      "command": "java",
      "args": ["-jar", "/absolute/path/to/solr-mcp/build/libs/solr-mcp-1.0.0-SNAPSHOT.jar"],
      "env": { "SOLR_URL": "http://localhost:8983/solr/" }
    }
  }
}
```

Using a different client, or want STDIO/HTTP/Docker options? See the per-client guides:
**[Claude Desktop](docs/clients/claude-desktop.md)** ·
**[Claude Code](docs/clients/claude-code.md)** ·
**[Codex](docs/clients/codex.md)** ·
**[ChatGPT](docs/clients/chatgpt.md)** (HTTP only) ·
**[VS Code / Copilot](docs/clients/vs-code.md)** ·
**[Cursor](docs/clients/cursor.md)** ·
**[JetBrains](docs/clients/jetbrains.md)** ·
**[Zed](docs/clients/zed.md)** ·
**[MCP Inspector](docs/clients/mcp-inspector.md)**.

#### 4. Try it out

- *"What collections are available in Solr?"*
- *"Search the films collection for movies directed by Steven Spielberg"*
- *"Show me the schema for the films collection"*
- *"Index this JSON into the books collection: [{"id": "1", "title": "The Great Gatsby", "author": "F. Scott Fitzgerald"}]"*

## Example prompts

**Searching**
- *"Find sci-fi movies released after 2000 and show the genre breakdown"*
- *"Search films for movies with 'war' in the title, sorted by year"*
- *"Show me the top 5 most recent films"*

**Indexing**
- *"Index this JSON into the books collection: [{"id": "1", "title": "1984", "author": "George Orwell"}]"*
- *"Create a new collection called products"*

**Managing**
- *"Is the films collection healthy?"*
- *"How many documents are in the films collection?"*
- *"Show me the schema for the films collection"*

## What you can do

### Tools

| Tool | Description |
|------|-------------|
| `search` | Full-text search with filtering, faceting, sorting, and pagination. Each hit has `id` (the uniqueKey value), `score` and its other `fields`; `facets` lists each field's value counts |
| `index-json-documents` | Index documents passed as a JSON array of objects into a collection; returns `documentsSubmitted`, `documentsIndexed`, `fieldNames` (up to 50 names in sort order) and `fieldCount` (how many there are), and fails if Solr rejects every document |
| `index-url` | Index a JSON, CSV, Solr update XML or Markdown document from an http(s) URL on the allow-list (both transports; any size: JSON, CSV and XML stream into Solr). Returns `collection` and `format`; Markdown also returns the counts and field names of `index-markdown-documents` |
| `index-csv-documents` | Index documents from a CSV string via Solr's CSV handler; repeat a column name for multi-valued fields. Returns `collection` and `format` only: Solr reports no document count |
| `index-xml-documents` | Index documents from Solr update XML (`<add><doc><field name="...">`); only `<add>` blocks are accepted. Returns `collection` and `format` only: Solr reports no document count |
| `index-markdown-documents` | Index markdown documents into a collection (one array element per document), extracting front matter, title, headings, and body text; returns `documentsSubmitted`, `documentsIndexed`, `fieldNames` (up to 50 names in sort order) and `fieldCount` (how many there are), and fails if Solr rejects every document |
| `create-collection` | Create a collection (configSet, numShards, replicationFactor optional — default: a private copy of `_default`, `1`, `1`); reports the settings it used |
| `list-collections` | List all available Solr collections |
| `get-collection-stats` | Size and performance of one collection: document and segment counts, cache and request handler statistics |
| `check-health` | Check that a collection answers a ping and a query; an unhealthy result names a fixed `reason` such as `COLLECTION_NOT_FOUND`. It does not report replica state; use `get-cluster-status` for that |
| `get-cluster-status` | Cluster-wide view from Solr's CLUSTERSTATUS: `liveNodes`, then each collection's shards and replicas with their `state`, `leader` and `nodeName` |
| `list-configsets` | List the configsets in the cluster, to pick one for `create-collection` |
| `add-fields` | Add fields to a collection schema (additive only; existing fields cannot be modified) |
| `add-field-types` | Add field types — custom analyzers, `DenseVectorField` for semantic search, etc. |
| `get-schema` | Retrieve the full schema: field types, analyzers, dynamic-field patterns, copy fields |
| `list-fields` | List the fields that hold data in a collection, with types, flags and document counts |
| `list-aliases` | List all Solr aliases, the collections each points to, and their properties |
| `create-alias` | Create or update a Solr alias pointing to a list of collections; returns the alias as Solr then holds it |
| `delete-alias` | Delete a Solr alias (underlying collections are not affected) |

Every tool advertises MCP behavior hints (`readOnlyHint`, `destructiveHint`, `idempotentHint`) so clients can build sensible approval UX — `search` and the metadata tools are read-only, indexing is destructive but idempotent, schema modification is additive.

**Index from a URL:** call `index-url` with
`{"collection":"shows","url":"https://raw.githubusercontent.com/apache/solr-mcp/main/src/test/resources/shows.json"}`
in either transport. The server fetches the URL from its own network with no
credentials or custom headers, so `localhost` means the server, not your client.
Only allow-listed hosts are fetched: by default `raw.githubusercontent.com`,
`*.githubusercontent.com` and `github.com`. `SOLR_INDEX_URL_ALLOWED_HOSTS` takes a
comma-separated list of exact hosts, `*.suffix` patterns, or `*` for any host the
server can reach; link-local addresses and the addresses in
`SOLR_INDEX_URL_BLOCKED_ADDRESSES` are always refused. That list defaults to the
known cloud-metadata addresses that are not link-local (`fd00:ec2::254`,
`100.100.100.200`, `168.63.129.16`: AWS IPv6, Alibaba Cloud, Azure) and takes
comma-separated IP literals only; setting it replaces the defaults, so include them
when adding addresses. There is no size limit: JSON, CSV
and XML stream from the URL straight into Solr's update handlers without being held
in the server's memory (XML must be a Solr `<add>` block, as for
`index-xml-documents`), and Markdown is read whole and parsed by the server. The
commit is sent only once the whole document has arrived; if the source stops
partway, the tool says so and nothing is committed, though documents Solr had already
read may appear later, so re-run the call. For a file on your own machine, index
directly with Solr, for example `bin/solr post -c shows shows.json`. The format comes
from the URL path extension, then the `Content-Type`; add `"format":"csv"` when
neither identifies it. Non-2xx responses and HTML pages are errors.
`SOLR_INDEX_URL_CONNECT_TIMEOUT` (`10s`), `SOLR_INDEX_URL_READ_TIMEOUT` (`30s`, per
read) and `SOLR_INDEX_URL_TOTAL_TIMEOUT` (`5m`, the whole fetch including redirects)
bound one fetch, and `SOLR_INDEX_URL_MAX_CONCURRENT_FETCHES` (`4`) bounds how many run
at once; a call beyond that limit fails immediately with a retry message.

### Resources

| Resource URI | Description |
|--------------|-------------|
| `solr://collections` | List of all Solr collections in the cluster |
| `solr://{collection}/schema` | Schema definition for a collection (supports autocompletion) |
| `solr://cluster/status` | Live nodes and the state of every shard and replica, as `get-cluster-status` reports it |
| `solr://{collection}/fields` | Fields that hold data in a collection, as `list-fields` returns them (supports autocompletion) |

### Prompts

Slash-command-style workflow templates that walk the assistant through a canonical Solr workflow.

| Prompt | Arguments | Purpose |
|--------|-----------|---------|
| `explore-collections` | — | List collections and characterise each by stats and health |
| `setup-collection` | `name`, `purpose` (optional) | Pick configset / shards / replication factor, create the collection, verify it |
| `view-schema` | `collection` | Read-only schema walkthrough |
| `design-schema` | `collection`, `datasetDescription`, `sampleDocument` (optional) | Choose field types and apply additive schema changes |
| `index-data` | `collection`, `format` (`json` / `csv` / `xml`), `sample` (optional) | Pick the right indexing tool and confirm the result |
| `search-collection` | `collection`, `question` | Translate a natural-language question into a Solr query |

### Completions

The server implements MCP argument autocompletion, so clients can suggest valid values as you type:

- **Resource arguments** — the `{collection}` segment of `solr://{collection}/schema` and `solr://{collection}/fields` completes to live collection names.
- **Prompt arguments** — the `collection` argument of the `search-collection`, `index-data`, `view-schema`, and `design-schema` prompts completes to live collection names.

Suggestions are matched case-insensitively by prefix and capped per request.

## Screenshots

**Claude Desktop (STDIO)** — answering a question about the `films` collection with the server's tools:

![Claude Desktop calling Solr MCP tools over STDIO](images/claude-stdio.png)

<details>
<summary><b>MCP Inspector</b> — STDIO, HTTP, OAuth2, resources, prompts and completions</summary>

**STDIO** — the Inspector launches the server with `java -jar`; the protocol log shows the tool, prompt and resource lists coming back:

![MCP Inspector connected to the server over STDIO](images/mcp-inspector-stdio.png)

**HTTP** — connected over Streamable HTTP at `http://localhost:8080/mcp`. Without a token the client connects and lists tools; calling them needs a bearer token:

![MCP Inspector connected to the server over Streamable HTTP](images/mcp-inspector-http.png)

**HTTP with OAuth2** — the bearer token goes in the server's **Settings → Custom Headers**:

![MCP Inspector custom Authorization header](images/mcp-inspector-http-oauth-headers.png)

With a valid token, tool calls succeed — here `check-health` on `films`:

![MCP Inspector check-health succeeding with a bearer token](images/mcp-inspector-http-oauth-success.png)

Without one, every tool call returns `Access Denied`:

![MCP Inspector search denied without a bearer token](images/mcp-inspector-http-oauth-failure.png)

**Resources** — reading `solr://collections`:

![MCP Inspector reading the solr://collections resource](images/mcp-inspector-list-resources.png)

**Completions** — the `{collection}` argument of `solr://{collection}/schema` completes to live collection names:

![MCP Inspector completing the collection argument](images/mcp-inspector-resource-completion.png)

**Prompts** — the `collection` argument of `search-collection` completes the same way:

![MCP Inspector completing a prompt's collection argument](images/mcp-inspector-prompt-completion.png)

</details>

## Configuration

The server reads configuration from environment variables. The essentials:

| Variable | Description | Default |
|----------|-------------|---------|
| `SOLR_URL` | Solr base URL | `http://localhost:8983/solr/` |
| `PROFILES` | Transport mode: `stdio` (default, for Claude Desktop) or `http` (remote / multi-client) | `stdio` |
| `MCP_PROTOCOL` | MCP spec revision: the 2025 revisions today's clients speak (default), or `modern` for the [2026-07-28 revision](docs/modern-protocol.md) | `stateless` (HTTP), `streamable` (STDIO) |

Running in **HTTP mode** — OAuth2, CORS, and the `HTTP_SECURITY_ENABLED` toggle (secured by default) — is covered in the [security docs](docs/security/). Tracing, metrics and log-export env vars (`OTEL_SAMPLING_PROBABILITY`, `OTEL_TRACES_URL`, `OTEL_METRICS_URL`, `OTEL_LOGS_URL`) are covered in [Observability](docs/observability.md).

## Least-Privilege Best Practices

To protect your Apache Solr cluster, apply least-privilege principles across three distinct defense-in-depth layers:

1. **Backend Solr permissions (Solr Layer):** Scope the credentials configured in `SOLR_USERNAME`/`SOLR_PASSWORD` using Solr's [Rule-Based Authorization Plugin](https://solr.apache.org/guide/solr/latest/deployment-guide/rule-based-authorization-plugin.html). Restrict the user to only the collections and operations required.
2. **Identity Provider scopes (Server Layer):** In HTTP mode, grant only the necessary functional scopes in the OAuth2 access token, and grant `solr:write` and `solr:admin` per user, not just per client. An IdP that hands an optional scope to anyone who requests it lets any user mint an admin token ([Keycloak setup](docs/security/keycloak.md#option-a-keycloak-client-scopes-recommended)):
   - `solr:read` — Read-only querying, schema inspection, and metadata
   - `solr:write` — Indexing documents (JSON, CSV, XML, Markdown)
   - `solr:admin` — Administrative actions (creating collections/aliases, deleting aliases, adding fields and field types)
3. **Client tool permissions (Client Layer):** In MCP clients such as Claude Code, explicitly restrict or allow specific tools in `.claude/settings.json`:

```json
{
  "permissions": {
    "allow": [
      "mcp__solr-mcp__search",
      "mcp__solr-mcp__list-collections",
      "mcp__solr-mcp__get-collection-stats",
      "mcp__solr-mcp__check-health",
      "mcp__solr-mcp__get-schema",
      "mcp__solr-mcp__list-fields",
      "mcp__solr-mcp__list-aliases",
      "mcp__solr-mcp__get-cluster-status",
      "mcp__solr-mcp__list-configsets"
    ],
    "deny": [
      "mcp__solr-mcp__create-collection",
      "mcp__solr-mcp__create-alias",
      "mcp__solr-mcp__delete-alias",
      "mcp__solr-mcp__add-fields",
      "mcp__solr-mcp__add-field-types",
      "mcp__solr-mcp__index-json-documents",
      "mcp__solr-mcp__index-csv-documents",
      "mcp__solr-mcp__index-xml-documents",
      "mcp__solr-mcp__index-markdown-documents"
    ]
  }
}
```

## Documentation

**Using it**
- [Quick start](#quick-start) · [Client setup](docs/clients/) — Claude Desktop, Claude Code, Codex, ChatGPT, VS Code, Cursor, JetBrains, Zed, MCP Inspector
- [Tutorial: your first collection](docs/tutorial.md) — index a dataset twice, schemaless then with a designed schema, and see why field types matter
- [Observability](docs/observability.md) — OpenTelemetry traces, metrics, logs
- [MCP 2026-07-28 protocol (`MCP_PROTOCOL=modern`)](docs/modern-protocol.md) — opting in to the newest spec revision, and what it changes for clients
- Security: [Deployment model (single-tenant)](docs/security/deployment-model.md) · [STDIO model](docs/security/stdio.md) · [HTTP model](docs/security/http.md) · OAuth2 setup: [Auth0](docs/security/auth0.md) · [Keycloak](docs/security/keycloak.md)

**Developing it**
- [Development guide](dev-docs/DEVELOPMENT.md) — build, run, test, IDE, native image, SBOM · [Architecture](dev-docs/ARCHITECTURE.md)
- [Deployment](dev-docs/DEPLOYMENT.md) — Docker images, the three-image matrix, registries, Kubernetes · [Troubleshooting](dev-docs/TROUBLESHOOTING.md)
- [GraalVM native image spec](dev-docs/graalvm-native-image.md) · [Changelog guide](dev-docs/CHANGELOG_GUIDE.md) · [Contributing](CONTRIBUTING.md)

> **Container images:** published images are not yet available on a public registry. The Docker examples in the client guides use a **locally built** image — build it with `./gradlew jibDockerBuild` (produces `solr-mcp:latest`). See [Building Docker images](dev-docs/DEPLOYMENT.md#docker-images-with-jib).

## Community

- **Website:** https://solr.apache.org/mcp
- **Slack:** [`#solr-mcp`](https://the-asf.slack.com/archives/C09TVG3BM1P) in the `the-asf` workspace
- **Mailing lists:** Shared with Apache Solr — see [mailing lists](https://solr.apache.org/community.html#mailing-lists-chat)
- **Issues:** https://github.com/apache/solr-mcp/issues
- **Discussions:** https://github.com/apache/solr-mcp/discussions

## License

Apache License 2.0 — see [LICENSE](LICENSE).

## Acknowledgments

Built with [Spring AI MCP](https://spring.io/projects/spring-ai), [Apache Solr](https://solr.apache.org/), [Jib](https://github.com/GoogleContainerTools/jib), [Paketo Buildpacks](https://paketo.io/), [Testcontainers](https://www.testcontainers.org/), and [Spring AI MCP Security](https://github.com/spring-ai-community/mcp-security).
