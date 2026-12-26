# Kubernetes

The chart in [`deploy/helm/solr-mcp/`](../deploy/helm/solr-mcp/) runs the server in HTTP mode next to
a `SolrCloud` managed by the [Apache Solr Operator](https://solr.apache.org/operator/). It derives
the Solr URL from the SolrCloud's common service and reads the password from the operator's bootstrap
secret. The chart is not published to a chart repository; install it from a source checkout.

## Install

```bash
helm install solr-mcp deploy/helm/solr-mcp -n <namespace> \
  --set solrCloud.name=films \
  --set mcp.security.issuerUri=https://<your-issuer>
```

Install into the SolrCloud's namespace. `NOTES` prints the endpoint after the install.

> **Container images:** published images are not yet available on a public registry. Until they are,
> build the image (`./gradlew jibDockerBuild`), make it available to your cluster, and add
> `--set image.repository=<repository> --set image.tag=<tag>`.

Without `mcp.security.issuerUri` the server starts, but every tool call returns `Access Denied`.
`--set mcp.security.enabled=false` removes authentication and is for local testing only.

## Solr credentials

The default user is `admin`. In the `security.json` that the operator bootstraps, only `admin` may
index documents or edit the schema. The `solr` user can read and create collections, so the indexing
and schema tools would fail with it. Never use the `<name>-solrcloud-basic-auth` secret: it holds the
operator's own probe identity.

For anything beyond a trial, create a user for this server through the Solr
[Security API](https://solr.apache.org/guide/solr/latest/deployment-guide/basic-authentication-plugin.html),
grant it only what you want the AI client to do, and put its password in a secret:

```bash
helm install solr-mcp deploy/helm/solr-mcp -n <namespace> \
  --set solrCloud.name=films \
  --set auth.secretName=solr-mcp-credentials \
  --set auth.username=solr-mcp \
  --set auth.passwordKey=password \
  --set mcp.security.issuerUri=https://<your-issuer>
```

The same three `auth.*` values apply when you provide your own `security.json`
(`spec.solrSecurity.bootstrapSecurityJson`), because the operator then creates no bootstrap secret.
Set `auth.enabled=false` for a Solr without authentication.

A pod can only read secrets in its own namespace. If you set `solrCloud.namespace` to another
namespace, create the secret in the release namespace.

## One release per user

The supported deployment mode is one instance per user: every caller who passes OAuth2 acts in Solr
with the credentials configured here. Install one release per Solr identity, and do not share a
release that holds `admin` credentials. See the [deployment model](security/deployment-model.md).

## Ingress

```bash
helm upgrade --install solr-mcp deploy/helm/solr-mcp -n <namespace> \
  --set solrCloud.name=films \
  --set mcp.security.issuerUri=https://<your-issuer> \
  --set ingress.enabled=true \
  --set ingress.className=<class> \
  --set ingress.host=mcp.example.com
```

Set `ingress.tls` to terminate TLS at the Ingress. Configure your identity provider to put
`https://<ingress host>/mcp` in the token's `aud` claim (see [HTTP security](security/http.md)). The
chart sets `SERVER_REQUEST_HEADER_FORWARDED_STRATEGY=web-server` so the server sees the public scheme and host.

## NetworkPolicy

By default the pod may only open connections to:

- DNS: pods labelled `k8s-app: kube-dns` in `kube-system`
- the SolrCloud's pods, on `solrCloud.podPort`
- any address on TCP 443, when `mcp.security.issuerUri` is set

Add everything else through `networkPolicy.extraEgress`. In particular:

- With `solr.url` there is no Solr rule; add one.
- An issuer on a port other than 443 needs a rule. The server contacts the issuer at startup and
  restarts in a loop if it cannot.
- With `otel.enabled=true`, add a rule for the collector.
- If your cluster resolves DNS some other way (for example NodeLocal DNSCache), add a rule for it.

To replace the broad 443 rule with a narrower one, set `networkPolicy.allowIssuerEgress=false`.
Incoming traffic is not restricted.

## A Solr the operator does not manage

Set `solr.url`, and `auth.secretName` or `auth.enabled=false`. A Solr that serves HTTPS from a private
CA is not supported yet; see [#222](https://github.com/apache/solr-mcp/issues/222).

## Native image

```bash
--set image.repository=ghcr.io/apache/solr-mcp --set image.tag=<version>-native-http
```

Use `native-http`; the `native-stdio` image has no HTTP transport. Two things differ from the JVM
image, because both are fixed when the native image is built:

- Security cannot be turned off.
- The trace and log export switches are ignored. With `otel.enabled=false` only metrics stop, and
  failed trace and log exports to `localhost:4318` are logged.

## Settings

| Key | Default | Meaning |
|-----|---------|---------|
| `image.repository` | `apache/solr-mcp` | Image repository |
| `image.tag` | chart `appVersion` | Image tag |
| `image.pullPolicy` | `IfNotPresent` | |
| `solrCloud.name` | | `SolrCloud` name; required unless `solr.url` is set |
| `solrCloud.namespace` | release namespace | Namespace of the SolrCloud |
| `solrCloud.commonServicePort` | `80` | Must match `spec.solrAddressability.commonServicePort` |
| `solrCloud.podPort` | `8983` | Solr pod port, for the NetworkPolicy |
| `solr.url` | | Overrides the derived URL |
| `auth.enabled` | `true` | Use basic auth against Solr |
| `auth.secretName` | `<name>-solrcloud-security-bootstrap` | Secret with the password |
| `auth.username` | `admin` | Solr user |
| `auth.passwordKey` | `auth.username` | Key in the secret |
| `mcp.security.enabled` | `true` | OAuth2 on the MCP endpoint |
| `mcp.security.issuerUri` | | OAuth2 issuer |
| `mcp.corsAllowedOrigins` | application default | Allowed CORS origins |
| `replicas` | `1` | The HTTP transport is stateless; no session affinity is needed |
| `resources` | 250m CPU, 512Mi, limit 1Gi | Container resources |
| `otel.enabled` | `false` | Export telemetry over OTLP/HTTP |
| `otel.tracesUrl`, `otel.metricsUrl`, `otel.logsUrl` | | Full signal URLs |
| `otel.samplingProbability` | `1.0` | Trace sampling |
| `ingress.enabled`, `ingress.className`, `ingress.host`, `ingress.tls` | off | Ingress |
| `networkPolicy.enabled` | `true` | Restrict egress |
| `networkPolicy.allowIssuerEgress` | `true` | The TCP 443 rule |
| `networkPolicy.extraEgress` | `[]` | Further egress rules |
| `serviceAccount.create` | `true` | A ServiceAccount with no permissions and no token |
