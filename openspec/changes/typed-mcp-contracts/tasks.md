# Tasks

Each numbered group is one PR off `main` (design D8). Merge order is 2, 4, 1, then 3, 5, 6: group 1 turns on `generateOutputSchema` for every tool that returns a non-`String`, and the SDK fails any call whose result does not match its schema, so the alias, collection and schema records are reshaped first. Every group ends green on `./gradlew spotlessApply build` and `./gradlew nativeTest -Pnative`, with 0 failures and 0 skipped tests beyond the `@DisabledInNativeImage` Mockito ones.

## 1. Contract test scaffolding and MCP result types

- [x] 1.1 Add `McpContractConformanceIntegrationTest` (legacy) and `McpModernContractConformanceIntegrationTest` (modern). For every tool that publishes an `outputSchema`, they:
  - assert the schema describes an object;
  - call the tool against Testcontainers Solr and assert the call succeeds, which means the SDK's schema validation passed;
  - assert the first text block parses to the same JSON as `structuredContent`.

  Verify: both tests run on both protocols, and every flagged tool has sample arguments.
- [x] 1.2 Flag `check-health` alone with `generateOutputSchema = true` as a probe (`list-collections` still returns a bare array until group 2, and an `outputSchema` must be an object). Record in the PR description whether the modern path adds the text copy and validates like the legacy handler. Verify: the 1.1 test passes on legacy. Its result on modern decides whether step 6 is held for modern (design Risks).
- [x] 1.3 Return `GetPromptResult` from all six prompts: the annotation's description, plus one `USER` message with today's `PromptText` text. Verify: the prompt unit tests and the `prompts/get` cases in `McpClientIntegrationTestBase` assert the description, role and text.
- [x] 1.4 Return `ReadResourceResult` with one `application/json` `TextResourceContents` from `solr://collections`, `solr://{collection}/schema` and `solr://{collection}/fields`, keeping the fixed error messages. Verify: the resource tests assert the `uri`, the `mimeType`, and text equal to the matching tool's JSON.
- [x] 1.5 Return `CompleteResult` with `total` and `hasMore` from all six completion handlers, counting every match before the 100 cap. Verify: unit tests cover 0, 99, 100 and 150 matching collections.
- [x] 1.6 Document the contract rules from the `mcp-contracts` spec in `AGENTS.md`, under an "MCP contracts" section beside "Architecture". Verify: the section names each rule the spec states.
- [x] 1.7 Set `generateOutputSchema = true` on every tool whose method returns a record (not a `String` or a `List`), with sample arguments for each in the conformance test. Verify: the conformance tests pass for every flagged tool on both protocols once groups 2 and 4 are merged.

## 2. Alias and collection contracts (reworks #294)

- [x] 2.1 Move `AliasService` to `alias/`. Add `Alias` and `AliasDeletion`; `list-aliases` returns `List<Alias>`, built from `getAliasesAsLists()` and `getAliasProperties()` and sorted by name. Delete `AliasResult`. Verify: `AliasServiceTest` covers two targets plus a property, and the no-aliases case.
- [x] 2.2 Change the `create-alias` input `collections` to `List<String>` (non-empty), and return the alias read back from `LISTALIASES`. Verify: the `alias-management` "Re-pointing an alias that has properties" scenario passes in `AliasServiceIntegrationTest`.
- [x] 2.3 Check whether Solr's `DELETEALIAS` fails for an unknown alias on 9.4 and 10. If it is a no-op, look the alias up first and throw. Verify: an integration test deleting `nope` gets `isError: true` on both versions (`-Dsolr.test.image`).
- [x] 2.4 Add `Collection(name)`, and return `List<Collection>` from `list-collections` and the collections resource. Verify: `CollectionServiceTest` and `McpClientIntegrationTestBase.listCollectionsContainsCreatedCollection` parse `[{"name": ...}]`.
- [x] 2.5 Replace `Dtos.java` with `CollectionMetrics` (nested `IndexStats`, `QueryStats`, `CacheStats`, `CacheInfo` with `hitRatio`, `HandlerStats`, `HandlerInfo`; no timestamp) and `HealthStatus`, whose `reason` is the server enum from design D5. Verify: tests cover the Solr 9 and Solr 10 (no `caches`/`handlers`) stats, and an unhealthy check whose `reason` holds no exception text.
- [x] 2.6 Reduce `CollectionCreationResult` to `name`, `configSet`, `numShards` and `replicationFactor`, reporting the applied defaults. Verify: the "Defaults applied" scenario passes in `CollectionServiceIntegrationTest`.
- [x] 2.7 Confirm every optional component is `@Nullable` (design D2), and update `SolrNativeHints` and `SolrNativeHintsTest`. Verify: `nativeTest -Pnative` is green, and the group-1 conformance test passes for the seven alias and collection tools when group 1 is rebased onto this group.
- [x] 2.8 Update the README tool table and the docs-site collection and alias tool pages with the new outputs and the `create-alias` input. Verify: `./gradlew build` (RAT and site checks) is green.

## 3. Search contract

- [x] 3.1 Read the uniqueKey with the Schema API on every search (design D4). Add the uniqueKey to `fl` when the client's `fields` leaves it out. Verify: `SearchServiceIntegrationTest` reports a `sku` uniqueKey as `id`, and `SearchServiceTest.search_FieldsWithoutUniqueKey_AddsItToFl` adds it to a narrowed `fl`.
- [x] 3.2 Replace `SearchResponse.documents` with `List<SearchHit(id, score?, fields)>` and `facets` with `List<FacetField(field, List<FacetValue(value, count)>)>`. Verify: `SearchServiceTest` and `SearchServiceIntegrationTest` cover a non-`id` uniqueKey, a request with `score`, a `fields` list without the uniqueKey, facet order, and no facets.
- [x] 3.3 Confirm every optional component is `@Nullable` (design D2), update `SolrNativeHints`, and update the README and docs-site search pages and the `search-collection` prompt text where it describes the output. Verify: the 1.1 test passes for `search`, and `nativeTest -Pnative` is green.

## 4. Schema contract

- [x] 4.1 Map `get-schema` from SolrJ's `SchemaRepresentation` and `list-fields` from SolrJ's `LukeResponse.FieldInfo`, decoding flag letters with `FieldInfo.parseFlags` into SolrJ's `FieldFlag`, written by constant name. Verify: `SchemaServiceTest` and `ListFieldsIntegrationTest` cover the decoded flags and the absence of Luke letters.
- [x] 4.2 Rework `CollectionSchema`:
  - `Field`/`FieldType` declare the spec's properties as nullable booleans;
  - field types get `parameters: Map<String, String>`;
  - `Analyzer` holds `AnalyzerComponent(name?, className?, parameters)`;
  - all `other` maps are removed.

  Verify: tests cover an explicit `stored: false`, a dropped unknown field attribute, `positionIncrementGap` in `parameters`, and the `standard`/`lowercase` chain.
- [x] 4.3 Rework `FieldListing` to a name-sorted `List<IndexedField>` with `flags: Set<FieldFlag>`, and no `other` map. Verify: `list-fields` tests cover a dynamic-field instance, and the absence of Luke letters.
- [x] 4.4 Change `add-fields` to take `List<CollectionSchema.Field>` and `add-field-types` to take `List<CollectionSchema.FieldType>`, mapping to SolrJ's `SchemaRequest` builders. Required properties and types are enforced by the SDK's input validation; like other tool arguments, properties the contract does not name are not checked by the server. Verify: integration tests cover adding `year`/`pint`/`docValues` and a round trip of a field and of a text field type through `get-schema`.
- [x] 4.5 Confirm every optional component is `@Nullable` (design D2), update `SolrNativeHints`, and update the README, the docs-site schema pages and the `view-schema`/`design-schema` prompt text that shows field JSON. Verify: `nativeTest -Pnative` is green, and the group-1 conformance test passes for the four schema tools when group 1 is rebased onto this group.
- [x] 4.6 Add nullable `meta: Map<String, Object>` to `CollectionSchema`, `Field` and `FieldType` for SOLR-18674's schema metadata (#314, #343). `get-schema` sends `includeMetadata=true`, which Solr before 10.2 ignores. SolrJ 10.1's `SchemaResponse` parses the schema through `extractAttributeMap`, which drops every `NamedList` and `List` value, so `get-schema` reads only the `meta` key, by name, from the raw response `SchemaResponse.getResponse()` keeps, until a released SolrJ carries SOLR-18681. `add-fields` and `add-field-types` send `meta` unchanged. Verify: `SchemaServiceTest` covers the object form, `includeMetadata=true`, absence, both add requests and a `get-schema` to `add-fields` round trip; `SchemaServiceIntegrationTest` compares `meta` with the Schema API's own on every element, including against `apache/solr-nightly:11.0.0-SNAPSHOT-slim`.

## 5. Indexing contract

- [x] 5.1 Add `IndexingResult(collection, format, documentsSubmitted?, documentsIndexed?, fieldNames?)`. Return it from all four indexing tools, with counts and field names only for JSON and Markdown. Verify: `IndexingServiceTest` covers all-accepted, partially-rejected (5 submitted, 3 indexed), Markdown sections, and CSV/XML without counts.
- [x] 5.2 Confirm every optional component is `@Nullable` (design D2), set `generateOutputSchema = true` on the four indexing tools, update `SolrNativeHints`, and update the README, the docs-site indexing pages and the `index-data` prompt text that quotes the old sentence. Verify: the 1.1 test passes for these tools, and `nativeTest -Pnative` is green.

## 6. Whole-surface checks

- [x] 6.1 Make the 1.1 test assert, over `tools/list`, that every tool except the three list tools publishes an `outputSchema`, and that the same set has sample arguments. Verify: removing the flag from one tool locally makes the test fail.
- [x] 6.2 Run the full compatibility matrix (`-Dsolr.test.image` = 9.4, 9.9, 9.10, 10) and `./gradlew dockerIntegrationTest` for the Jib, native-stdio and native-http images. Verify: all green; record the results in the PR.
- [x] 6.3 Add an "MCP contracts" entry to the 1.0.0 changelog listing every changed output and input. Verify: `./gradlew getChangelog --unreleased` shows it.

## 7. Tool failures (D9)

- [x] 7.1 Add one shared helper that runs a Solr call and translates its failures as D9's table says: a `RuntimeException` with no cause, the original logged at `warn`. Verify: unit tests build real SolrJ 10 exceptions for each row and assert the message, that there is no cause, and that no host or URL appears.
- [x] 7.2 Move `search`'s own failure translation onto the helper, keeping its hints. Verify: `SearchServiceTest` and `SearchServiceIntegrationTest`.
- [x] 7.3 Route every Solr call of the alias, collection, schema and indexing tools through the helper, and drop `throws SolrServerException, IOException` from every `@McpTool` method. Verify: no `@McpTool` method declares a checked exception; each service's tests.
- [x] 7.4 Add failure conformance tests on both protocols. Every tool is called on a missing collection, then with `solr.url` pointing at a closed port. Each call must return `isError: true`, never a JSON-RPC error, with no `Error from server at`, `http://` or `https://` in its text. Verify: undoing one tool's translation locally makes the test fail.
- [x] 7.5 Finish 6.3: list the changed outputs and inputs in the 1.0.0 changelog, and state that every failure is an `isError` result. Add D9's error rules to the "MCP contracts" section of `AGENTS.md`. Verify: `./gradlew getChangelog --unreleased` shows them. There is no `[1.0.0]` section until the release patches the changelog.

## Workflow follow-up

- Archive the change with `openspec archive typed-mcp-contracts` after group 6 merges, so the six capabilities become `openspec/specs/`.
- #270 (`get-cluster-status`) adopts these rules before it merges.
