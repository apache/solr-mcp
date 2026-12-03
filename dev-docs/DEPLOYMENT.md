# Deployment Guide

This guide covers building Docker images, publishing to registries, and deploying the Solr MCP Server.

## Docker Images with Jib

This project uses [Jib](https://github.com/GoogleContainerTools/jib) to build optimized Docker images. Jib creates layered images for faster rebuilds and smaller sizes.

### Build to Docker Daemon

Build directly to your local Docker daemon (requires Docker installed):

```bash
./gradlew jibDockerBuild
```

This creates: `solr-mcp:1.0.0-SNAPSHOT`

Verify:
```bash
docker images | grep solr-mcp
```

### Push to Docker Hub

Authenticate and push (no local Docker daemon required):

```bash
# Login to Docker Hub
docker login

# Build and push
./gradlew jib -Djib.to.image=YOUR_DOCKERHUB_USERNAME/solr-mcp:1.0.0-SNAPSHOT
```

### Push to GitHub Container Registry

Authenticate and push (no local Docker daemon required):

```bash
# Create Personal Access Token with write:packages scope:
# https://github.com/settings/tokens

# Login to GHCR
export GITHUB_TOKEN=YOUR_GITHUB_TOKEN
echo $GITHUB_TOKEN | docker login ghcr.io -u YOUR_GITHUB_USERNAME --password-stdin

# Build and push
./gradlew jib -Djib.to.image=ghcr.io/YOUR_GITHUB_USERNAME/solr-mcp:1.0.0-SNAPSHOT
```

### Multi-Platform Support

Docker images are built with multi-platform support for:
- `linux/amd64` (Intel/AMD 64-bit)
- `linux/arm64` (Apple Silicon M1/M2/M3/M4/M5)

Jib automatically selects the appropriate platform or builds the first specified platform.

## Image variants — why three images

Three image artifacts cover the full transport × runtime matrix. The JVM image
is built with **Jib** (clean stdout, multi-arch); the two native variants are
built with **Paketo Cloud Native Buildpacks**.

| Image                              | Toolchain | Build command                                            | STDIO | HTTP |
|------------------------------------|-----------|----------------------------------------------------------|-------|------|
| `solr-mcp:<version>`               | Jib       | `./gradlew jibDockerBuild`                               | ✅    | ✅   |
| `solr-mcp:<version>-native-stdio`  | Paketo    | `./gradlew bootBuildImage -Pnative`                      | ✅    | ❌   |
| `solr-mcp:<version>-native-http`   | Paketo    | `./gradlew bootBuildImage -Pnative -Pprofile=http`       | ❌    | ✅   |

### Run commands

```bash
# STDIO — Jib JVM (default profile is stdio)
docker run -i --rm \
    -e SOLR_URL=http://host.docker.internal:8983/solr/ \
    solr-mcp:latest

# STDIO — native (faster startup, smaller image)
docker run -i --rm \
    -e SOLR_URL=http://host.docker.internal:8983/solr/ \
    solr-mcp:latest-native-stdio

# HTTP — Jib JVM
docker run -p 8080:8080 --rm \
    -e PROFILES=http \
    -e OTEL_TRACES_URL=http://host.docker.internal:4318/v1/traces \
    -e OTEL_METRICS_URL=http://host.docker.internal:4318/v1/metrics \
    -e OTEL_LOGS_URL=http://host.docker.internal:4318/v1/logs \
    -e SOLR_URL=http://host.docker.internal:8983/solr/ \
    solr-mcp:latest

# HTTP — native
docker run -p 8080:8080 --rm \
    -e PROFILES=http \
    -e OTEL_TRACES_URL=http://host.docker.internal:4318/v1/traces \
    -e OTEL_METRICS_URL=http://host.docker.internal:4318/v1/metrics \
    -e OTEL_LOGS_URL=http://host.docker.internal:4318/v1/logs \
    -e SOLR_URL=http://host.docker.internal:8983/solr/ \
    solr-mcp:latest-native-http
```

### Why two toolchains and three images

- **Jib's JVM image is dual-mode** because Jib uses a clean `java -jar`
  entrypoint with no launcher script. Stdout stays clean for MCP STDIO, and
  runtime `PROFILES=http` switches to web mode — one image serves both.
- **Paketo's JVM image is unsuitable for stdio** — its `libjvm` helpers
  (memory calculator, NMT, ca-certificates) write 6 lines to stdout before the
  JVM starts, breaking MCP's JSON-RPC stream. Verified end-to-end by
  `DockerImageMcpClientStdioIntegrationTest` (the Spring AI MCP client times out
  on `initialize()`). Filed upstream as
  [paketo-buildpacks/libjvm#482](https://github.com/paketo-buildpacks/libjvm/issues/482).
  So we use Jib for the JVM image and Paketo only for the native variants.
- **Native images must AOT-pin to one profile.** Spring AOT bakes
  `spring.main.web-application-type` into the binary at AOT time. Activating both
  profiles picks `servlet` (http overrides stdio), which forces Tomcat to start
  regardless of the runtime `PROFILES` value, breaking stdio. So we ship one
  native image per transport.

### Claude Desktop (native, STDIO)

```json
{
  "mcpServers": {
    "solr-mcp": {
      "command": "docker",
      "args": [
        "run", "-i", "--rm",
        "-e", "SOLR_URL=http://host.docker.internal:8983/solr/",
        "solr-mcp:latest-native-stdio"
      ]
    }
  }
}
```

See [graalvm-native-image.md](graalvm-native-image.md)
for the native image design and known risks.

## Running Docker Containers

### STDIO Mode (Default)

```bash
docker run -i --rm solr-mcp:1.0.0-SNAPSHOT
```

With custom Solr URL:
```bash
docker run -i --rm \
  -e SOLR_URL=http://your-solr-host:8983/solr/ \
  solr-mcp:1.0.0-SNAPSHOT
```

### HTTP Mode

```bash
docker run -p 8080:8080 --rm \
  -e PROFILES=http \
  -e OTEL_TRACES_URL=http://your-collector-host:4318/v1/traces \
  -e OTEL_METRICS_URL=http://your-collector-host:4318/v1/metrics \
  -e OTEL_LOGS_URL=http://your-collector-host:4318/v1/logs \
  -e SOLR_URL=http://your-solr-host:8983/solr/ \
  solr-mcp:1.0.0-SNAPSHOT
```

### Linux Host Networking

On Linux, to connect to Solr on the host machine:

```bash
docker run -i --rm \
  --add-host=host.docker.internal:host-gateway \
  -e SOLR_URL=http://host.docker.internal:8983/solr/ \
  solr-mcp:1.0.0-SNAPSHOT
```

## GitHub Actions CI/CD

### Workflows

- `.github/workflows/build-and-publish.yml` — Build, test, and publish Docker images
- `.github/workflows/release-publish.yml` — the `publish-mcp-registry` job publishes to the Model Context Protocol Registry after a release vote passes

### Docker image publishing

Automated Docker image publishing is not configured in this repository.
To publish images, use Jib from your local machine or set up your own workflow:

- Docker Hub:
  ```bash
  docker login
  ./gradlew jib -Djib.to.image=DOCKERHUB_USERNAME/solr-mcp:1.0.0-SNAPSHOT
  ```
- GitHub Container Registry (GHCR):
  ```bash
  export GITHUB_TOKEN=YOUR_GITHUB_TOKEN
  echo $GITHUB_TOKEN | docker login ghcr.io -u YOUR_GITHUB_USERNAME --password-stdin
  ./gradlew jib -Djib.to.image=ghcr.io/YOUR_GITHUB_USERNAME/solr-mcp:1.0.0-SNAPSHOT
  ```

### MCP Registry Publishing

The `publish-mcp-registry` job in `.github/workflows/release-publish.yml` publishes to the Model Context Protocol Registry.

**Triggers:**
- Version tags (e.g., `v0.1.0`)
- Manual workflow dispatch

**Authentication:**
Uses GitHub OIDC (no secrets required)

**Publishing Process:**

1. Tag a release:
   ```bash
   git tag v0.1.0
   git push origin v0.1.0
   ```

2. GitHub Actions automatically:
   - Updates `server.json` version
   - Authenticates with MCP Registry via OIDC
   - Publishes server metadata
   - Verifies publication

3. Verify in registry:
   ```bash
   curl "https://registry.modelcontextprotocol.io/v0/servers?search=io.github.apache/solr-mcp"
   ```

## MCP Registry Configuration

### server.json

The `server.json` file defines MCP registry metadata:

```json
{
  "$schema": "https://static.modelcontextprotocol.io/schemas/2025-10-17/server.schema.json",
  "name": "io.github.apache/solr-mcp",
  "description": "MCP server for Apache Solr",
  "version": "1.0.0",
  "packages": [
    {
      "registryType": "docker",
      "identifier": "ghcr.io/apache/solr-mcp",
      "version": "1.0.0-SNAPSHOT",
      "transport": {
        "type": "stdio"
      }
    }
  ]
}
```

### Docker Image Label

The Docker image includes an MCP label for registry discovery:

```kotlin
labels.set(
    mapOf(
        "io.modelcontextprotocol.server.name" to "io.github.apache/solr-mcp"
    )
)
```

## Manual MCP Registry Publishing

If you need to publish manually:

1. **Install MCP Publisher CLI**
   ```bash
   # macOS
   brew install modelcontextprotocol/tap/mcp-publisher

   # Or download from GitHub releases
   curl -L https://github.com/modelcontextprotocol/registry/releases/latest/download/mcp-publisher-[OS]-[ARCH].tar.gz | tar xz
   ```

2. **Authenticate**
   ```bash
   # GitHub OIDC (recommended)
   mcp-publisher login github-oidc

   # Or with token
   export MCP_GITHUB_TOKEN=your_token
   mcp-publisher login github
   ```

3. **Publish**
   ```bash
   mcp-publisher publish
   ```

## Docker Executable Configuration

Jib auto-detects Docker based on your operating system:

- **macOS**: `/usr/local/bin/docker`
- **Linux**: `/usr/bin/docker`
- **Windows**: `C:\Program Files\Docker\Docker\resources\bin\docker.exe`

Override if needed:
```bash
export DOCKER_EXECUTABLE=/custom/path/to/docker
./gradlew jibDockerBuild
```

Or in `gradle.properties`:
```properties
systemProp.DOCKER_EXECUTABLE=/custom/path/to/docker
```

## Production Deployment

### Using Docker Compose

Example `compose.yaml`:

```yaml
version: '3.8'

services:
  solr:
    image: solr:9.9-slim
    ports:
      - "8983:8983"
    volumes:
      - solr_data:/var/solr

  solr-mcp:
    image: ghcr.io/apache/solr-mcp:latest
    environment:
      - SOLR_URL=http://solr:8983/solr/
      - PROFILES=http
      # OTLP export; inside the container, the localhost:4318 default is the container itself
      - OTEL_TRACES_URL=http://your-collector-host:4318/v1/traces
      - OTEL_METRICS_URL=http://your-collector-host:4318/v1/metrics
      - OTEL_LOGS_URL=http://your-collector-host:4318/v1/logs
    ports:
      - "8080:8080"
    depends_on:
      - solr

volumes:
  solr_data:
```

### Rolling back

The server keeps no state of its own, so rolling back a release is a redeploy of the previous
image. Changes it has already made in Solr do not roll back with it.

- **Pin an exact version in production.** `latest`, `<major>` and `<major>.<minor>` move to the
  newest release each time one is published (`release-publish.yml`), and so do the
  `latest-native-<profile>` tags on GHCR. Run `apache/solr-mcp:<version>` or
  `ghcr.io/apache/solr-mcp:<version>-native-<profile>`, so that undoing a bad release means
  changing one tag back.
- **To roll back**, set the image to the previous `<version>` tag and redeploy:
  `docker compose up -d` after editing `compose.yaml`, or
  `kubectl set image deployment/solr-mcp solr-mcp=ghcr.io/apache/solr-mcp:<previous-version>` and
  `kubectl rollout status deployment/solr-mcp`. `kubectl rollout undo deployment/solr-mcp`
  does the same thing when the bad version was the last rollout.
- **Configuration** (`SOLR_URL`, `PROFILES`, `OAUTH2_*`, `MCP_CORS_ALLOWED_ORIGINS`) is read at
  startup. Restoring the previous environment and restarting the container reverts it.
- **Changes the server made in Solr stay in Solr.** Documents indexed through
  `index-*-documents`, collections from `create-collection`, aliases from `create-alias`, and
  fields or field types from `add-fields` and `add-field-types` persist after a rollback.
  `delete-alias` removes an alias. The server has no tool that removes documents, collections,
  fields or field types, so undo those directly in Solr: the Collections API (`DELETE`), a
  delete-by-query update, or the Schema API (`delete-field`, `delete-field-type`). Removing a field that has data needs a
  reindex. Snapshot or back up the collection before giving a new release write access.

### Using Kubernetes

Example deployment:

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: solr-mcp
spec:
  replicas: 2
  selector:
    matchLabels:
      app: solr-mcp
  template:
    metadata:
      labels:
        app: solr-mcp
    spec:
      containers:
      - name: solr-mcp
        image: ghcr.io/apache/solr-mcp:latest
        env:
        - name: SOLR_URL
          value: "http://solr-service:8983/solr/"
        - name: PROFILES
          value: "http"
        # OTLP export; inside the pod, the localhost:4318 default is the pod itself
        - name: OTEL_TRACES_URL
          value: "http://otel-collector:4318/v1/traces"
        - name: OTEL_METRICS_URL
          value: "http://otel-collector:4318/v1/metrics"
        - name: OTEL_LOGS_URL
          value: "http://otel-collector:4318/v1/logs"
        ports:
        - containerPort: 8080
---
apiVersion: v1
kind: Service
metadata:
  name: solr-mcp
spec:
  selector:
    app: solr-mcp
  ports:
  - port: 8080
    targetPort: 8080
```

## Security Considerations

### STDIO Transport
- Recommended for local deployments
- No network exposure
- OS-level process isolation
- Secure by default

### HTTP Transport
HTTP mode is **secured by default**: `HTTP_SECURITY_ENABLED` defaults to `true`,
and every tool call and every actuator endpoint except `/actuator/health`
requires a JWT bearer token from the issuer named by `OAUTH2_ISSUER_URI`. See
[docs/security/http.md](../docs/security/http.md) for the model and
[Keycloak](../docs/security/keycloak.md) / [Auth0](../docs/security/auth0.md)
for provider setup.

**Production requirements:**
1. **Use HTTPS** with TLS/SSL certificates
2. **Set `OAUTH2_ISSUER_URI`** and configure the IdP to put the server's public
   URL in the token's `aud` claim
3. **Keep the CORS allowlist explicit** (`MCP_CORS_ALLOWED_ORIGINS`, no wildcards)
4. **Network isolation** via firewall/VPN
5. **API Gateway** with rate limiting

**Recommendation:**
- Local development: HTTP on localhost only
- Claude Desktop: Always use STDIO
- Production remote: HTTP + OAuth2 + HTTPS + proper network security

## Monitoring

### Health Checks

The server exposes Spring Boot Actuator endpoints:

```bash
# Health check
curl http://localhost:8080/actuator/health

# Build info. Only /actuator/health is anonymous; every other actuator
# endpoint requires authentication when HTTP security is enabled (the default),
# so pass a bearer token:
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/actuator/info

# ...or run with HTTP_SECURITY_ENABLED=false for a local unsecured setup.
```

### Docker Health Check

Add to Dockerfile or compose.yaml:

```yaml
healthcheck:
  test: ["CMD", "curl", "-f", "http://localhost:8080/actuator/health"]
  interval: 30s
  timeout: 10s
  retries: 3
  start_period: 40s
```

## Backup and Recovery

### Solr Data

Backup Solr collections regularly:
```bash
# Using Solr API
curl "http://localhost:8983/solr/admin/collections?action=BACKUP&name=backup1&collection=books&location=/backup"
```

### Configuration

Version control all configuration files:
- `application.properties`
- `server.json`
- Docker Compose files
- Kubernetes manifests
