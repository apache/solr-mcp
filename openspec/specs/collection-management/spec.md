# collection-management Specification

## Purpose

Defines the contracts for listing collections (`list-collections` and the `solr://collections` resource), reading their metrics (`get-collection-stats`), checking their health (`check-health`) and creating them (`create-collection`).

## Requirements

### Requirement: Collections are listed as collection objects
`list-collections` SHALL return a JSON array with one `{name}` object per collection, in Solr's order. A cluster with no collections gives an empty array.

#### Scenario: Two collections
- **WHEN** the cluster has collections `books` and `films`
- **THEN** the result is `[{"name":"books"},{"name":"films"}]`

#### Scenario: Empty cluster
- **WHEN** the cluster has no collections
- **THEN** the result is `[]`

### Requirement: Collection metrics report index, cache and handler statistics
`get-collection-stats` SHALL return:
- `index`, with `numDocs` and `segmentCount`.
- `caches` and `handlers`, when Solr's `/admin/metrics` API reports them as JSON.
- `metricsCore`, the name of the one core `caches` and `handlers` were read from, when Solr reports metrics.

The tool SHALL NOT send a query to the collection, because Solr's handler and cache counters are cumulative and would count it.

Property names are the server's camelCase names, for example `hitRatio`.

#### Scenario: Solr 9
- **WHEN** a client reads the stats of a collection on Solr 9
- **THEN** the result has `index`, `caches`, `handlers` and `metricsCore`, and no timestamp

#### Scenario: Solr 10 without JSON metrics
- **WHEN** a client reads the stats of a collection on Solr 10
- **THEN** the result has `index` and omits `caches`, `handlers` and `metricsCore`

#### Scenario: Reading the stats twice
- **WHEN** a client reads the stats of a collection twice and nothing else queries it
- **THEN** the `/select` request count is the same in both results

### Requirement: Health is reported as a typed verdict
`check-health` SHALL return:
- `collection` and `healthy`.
- When healthy: `pingMillis` and `numDocs`.
- When not healthy: `reason`, one of `COLLECTION_NOT_FOUND`, `SOLR_UNREACHABLE`, `PING_FAILED` and `QUERY_FAILED`.

An unhealthy collection is a result, not a tool error.

#### Scenario: Healthy collection
- **WHEN** the ping of `books` succeeds
- **THEN** the result has `healthy: true`, a `pingMillis` value and `numDocs`, and no `reason`

#### Scenario: Unreachable collection
- **WHEN** the ping of `books` fails
- **THEN** the call succeeds with `healthy: false` and a `reason` that contains no host name, URL or Solr exception text

### Requirement: Creating a collection reports the settings used
`create-collection` SHALL return `name`, `configSet`, `numShards` and `replicationFactor`. These are the values the collection was created with, including the defaults the server applied for anything the client left out.

#### Scenario: Defaults applied
- **WHEN** a client creates `books` giving only the name
- **THEN** the result has `name` `books`, `numShards` 1, `replicationFactor` 1, and the configset the server chose

#### Scenario: Creation fails
- **WHEN** Solr rejects the creation, for example because the collection already exists
- **THEN** the call fails with `isError: true`
