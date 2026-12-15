/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.solr.mcp.server.indexing;

import io.micrometer.observation.annotation.Observed;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.Role;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.request.AbstractUpdateRequest;
import org.apache.solr.client.solrj.request.ContentStreamUpdateRequest;
import org.apache.solr.client.solrj.request.UpdateRequest;
import org.apache.solr.client.solrj.response.UpdateResponse;
import org.apache.solr.client.solrj.util.ClientUtils;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.common.util.ContentStreamBase;
import org.apache.solr.mcp.server.indexing.documentcreator.IndexingDocumentCreator;
import org.apache.solr.mcp.server.util.McpResults;
import org.apache.solr.mcp.server.util.PromptNames;
import org.apache.solr.mcp.server.util.PromptText;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Spring Service providing comprehensive document indexing capabilities for Apache Solr collections
 * through Model Context Protocol (MCP) integration.
 *
 * <p>This service handles the conversion of JSON, CSV, XML, and markdown documents into
 * Solr-compatible format and manages the indexing process with robust error handling. It employs a
 * schema-less approach where Solr automatically detects field types, eliminating the need for
 * predefined schema configuration.
 *
 * <p><strong>Core Features:</strong>
 *
 * <ul>
 *   <li><strong>Schema-less Indexing</strong>: Automatic field type detection by Solr
 *   <li><strong>JSON Processing</strong>: Support for complex nested JSON documents
 *   <li><strong>CSV Processing</strong>: CSV with a header row, forwarded as given to Solr's CSV
 *       update handler
 *   <li><strong>XML Processing</strong>: Solr update XML ({@code <add>} blocks), forwarded to
 *       Solr's XML update handler
 *   <li><strong>Markdown Processing</strong>: Support for markdown documents with front matter,
 *       title, and heading extraction
 *   <li><strong>Error Resilience</strong>: Individual document fallback when Solr rejects a
 *       document
 *   <li><strong>Field Names</strong>: Used as given in every format; nested JSON objects are
 *       flattened with underscores
 * </ul>
 *
 * <p><strong>MCP Tool Integration:</strong>
 *
 * <p>The service exposes indexing functionality as MCP tools that can be invoked by AI clients
 * through natural language requests. This enables seamless document ingestion workflows from
 * external data sources.
 *
 * <p><strong>JSON Document Processing:</strong>
 *
 * <p>The service processes JSON documents by flattening nested objects using underscore notation
 * (e.g., "user.name" becomes "user_name") and handles arrays by converting them to multi-valued
 * fields that Solr natively supports.
 *
 * <p><strong>Error Recovery:</strong>
 *
 * <p>JSON and markdown documents are sent in one update request. If Solr rejects it because of a
 * bad document, the service retries the documents individually to skip the problematic ones while
 * preserving valid ones.
 *
 * <p><strong>Example Usage:</strong>
 *
 * <pre>{@code
 * // Index JSON array of documents
 * String jsonData = "[{\"title\":\"Document 1\",\"content\":\"Content here\"}]";
 * indexingService.indexDocuments("my_collection", jsonData);
 *
 * // Programmatic document creation and indexing
 * List<SolrInputDocument> docs = indexingService.createSchemalessDocuments(jsonData);
 * int successful = indexingService.indexDocuments("my_collection", docs);
 * }</pre>
 *
 * @see SolrInputDocument
 * @see SolrClient
 * @see org.springframework.ai.tool.annotation.Tool
 */
@Service
@Observed
public class IndexingService {

  private static final Logger logger = LoggerFactory.getLogger(IndexingService.class);

  /** Solr's update handler, which parses a body by its content type. */
  private static final String UPDATE_HANDLER = "/update";

  /** Solr's JSON handler that reads every object as a document, never as an update command. */
  private static final String JSON_DOCS_HANDLER = "/update/json/docs";

  /** SolrJ client for communicating with Solr server */
  private final SolrClient solrClient;

  /** Service for creating SolrInputDocument objects from various data formats */
  private final IndexingDocumentCreator indexingDocumentCreator;

  /**
   * Constructs a new IndexingService with the required dependencies.
   *
   * <p>This constructor is automatically called by Spring's dependency injection framework during
   * application startup, providing the service with the necessary Solr client and configuration
   * components.
   *
   * @param solrClient the SolrJ client instance for communicating with Solr
   * @param indexingDocumentCreator the orchestrator that parses JSON and markdown input into {@code
   *     SolrInputDocument} batches
   * @see SolrClient
   */
  public IndexingService(SolrClient solrClient, IndexingDocumentCreator indexingDocumentCreator) {
    this.solrClient = solrClient;
    this.indexingDocumentCreator = indexingDocumentCreator;
  }

  /**
   * Indexes documents from a JSON string into a specified Solr collection.
   *
   * <p>This method serves as the primary entry point for document indexing operations and is
   * exposed as an MCP tool for AI client interactions. It processes JSON data containing document
   * arrays and indexes them using a schema-less approach.
   *
   * <p><strong>Supported JSON Formats:</strong>
   *
   * <ul>
   *   <li><strong>Document Array</strong>: {@code [{"field1":"value1"},{"field2":"value2"}]}
   *   <li><strong>Nested Objects</strong>: Automatically flattened with underscore notation
   *   <li><strong>Multi-valued Fields</strong>: Arrays converted to Solr multi-valued fields
   * </ul>
   *
   * <p><strong>Processing Workflow:</strong>
   *
   * <ol>
   *   <li>Parse JSON string into structured documents
   *   <li>Convert to schema-less SolrInputDocument objects
   *   <li>Index them in one request, with error handling
   *   <li>Commit changes to make documents searchable
   * </ol>
   *
   * <p><strong>MCP Tool Usage:</strong>
   *
   * <p>AI clients can invoke this method with natural language requests like "index these documents
   * into my_collection" or "add this JSON data to the search index".
   *
   * <p><strong>Error Handling:</strong>
   *
   * <p>If indexing fails, the method attempts individual document processing to maximize the number
   * of successfully indexed documents. Detailed error information is logged for troubleshooting
   * purposes.
   *
   * @param collection the name of the Solr collection to index documents into
   * @param documents the documents to index, one map per document
   * @return a human-readable summary reporting how many documents were successfully indexed
   * @throws IOException if there are critical errors in JSON parsing or Solr communication
   * @throws SolrServerException if Solr server encounters errors during indexing
   * @see IndexingDocumentCreator#createSchemalessDocumentsFromJson(List)
   * @see #indexDocuments(String, List)
   */
  @PreAuthorize("isAuthenticated()")
  @McpTool(
      name = "index-json-documents",
      annotations = @McpTool.McpAnnotations(idempotentHint = true),
      description =
          """
          Index documents passed as a JSON array of objects into Solr collection; one object \
          per document, multi-valued fields as arrays, nested objects flattened with underscores. \
          Pass the array itself, not a JSON string. Field names are used as given; the response \
          lists the field names as indexed""")
  public String indexJsonDocuments(
      @McpToolParam(description = "Solr collection to index into") String collection,
      @McpToolParam(description = "Documents to index: a JSON array with one object per document")
          List<Map<String, Object>> documents)
      throws IOException, SolrServerException {
    List<SolrInputDocument> schemalessDoc =
        indexingDocumentCreator.createSchemalessDocumentsFromJson(documents);
    int successCount = indexDocuments(collection, schemalessDoc);
    return "Successfully indexed "
        + successCount
        + " of "
        + schemalessDoc.size()
        + " documents into collection '"
        + collection
        + "'"
        + describeIndexedFields(schemalessDoc);
  }

  /**
   * Indexes CSV rows into a Solr collection by forwarding the payload, as given, to Solr's own CSV
   * update handler. Solr reads the header row for the field names and parses the rows; the server
   * does not inspect the payload. A column name repeated in the header yields a multi-valued field,
   * and empty cells are skipped. Solr accepts or rejects the payload as a whole.
   *
   * @param collection the name of the Solr collection to index documents into
   * @param csv CSV text with a header row
   * @return a human-readable confirmation that Solr accepted and committed the payload
   * @throws IOException if communication with Solr fails
   * @throws SolrServerException if Solr rejects the payload
   */
  @PreAuthorize("isAuthenticated()")
  @McpTool(
      name = "index-csv-documents",
      annotations = @McpTool.McpAnnotations(idempotentHint = true),
      description =
          """
          Index documents from CSV string into Solr collection via Solr's CSV handler. The first row \
          is the header and its column names are used as the field names, as given; repeat a column name \
          to make that field multi-valued; empty cells are skipped""")
  public String indexCsvDocuments(
      @McpToolParam(description = "Solr collection to index into") String collection,
      @McpToolParam(description = "CSV string containing documents to index") String csv)
      throws IOException, SolrServerException {
    ContentStreamUpdateRequest request = new ContentStreamUpdateRequest(UPDATE_HANDLER);
    request.setParam("header", "true");
    request.addContentStream(new ContentStreamBase.StringStream(csv, "text/csv; charset=UTF-8"));
    return forward(collection, request, "CSV payload");
  }

  /**
   * Indexes documents supplied in Solr's update XML format ({@code <add><doc><field
   * name="...">...</field></doc></add>}) by forwarding the payload to Solr's update handler. The
   * only server-side step is {@link SolrUpdateXml}: the same grammar carries {@code <delete>} and
   * {@code <commit>} commands that an indexing tool must not forward, so the root element must be
   * {@code <add>}. Solr parses the payload and accepts or rejects it as a whole.
   *
   * @param collection the name of the Solr collection to index documents into
   * @param xml a Solr {@code <add>} block
   * @return a human-readable confirmation that Solr accepted and committed the payload
   * @throws IOException if communication with Solr fails
   * @throws SolrServerException if Solr rejects the payload
   */
  @PreAuthorize("isAuthenticated()")
  @McpTool(
      name = "index-xml-documents",
      annotations = @McpTool.McpAnnotations(idempotentHint = true),
      description =
          """
          Index documents from Solr update XML into Solr collection: <add><doc><field name="id">1</field>\
          <field name="genres">a</field><field name="genres">b</field></doc></add>; repeat <field> for \
          multi-valued fields. Only <add> blocks are accepted; delete and commit commands are rejected. \
          Field names are used as given""")
  public String indexXmlDocuments(
      @McpToolParam(description = "Solr collection to index into") String collection,
      @McpToolParam(description = "Solr update XML: an <add> block of <doc> elements") String xml)
      throws IOException, SolrServerException {
    SolrUpdateXml.requireAddBlock(xml);
    ContentStreamUpdateRequest request = new ContentStreamUpdateRequest(UPDATE_HANDLER);
    request.addContentStream(new ContentStreamBase.StringStream(xml, ClientUtils.TEXT_XML));
    return forward(collection, request, "XML <add> block");
  }

  /**
   * Sends a payload to a Solr update handler and reports Solr's answer. The commit rides along on
   * the same request rather than following as a second round trip, so the status and query time
   * reported here cover the commit this message claims. Solr's update response carries no document
   * count, so none is claimed.
   *
   * <p>The commit is a soft one: {@code waitSearcher} keeps the documents searchable the moment the
   * tool returns, while the segment fsync is left to Solr's {@code autoCommit}, which the {@code
   * _default} configset enables at 15 s, so many small calls do not each force one.
   */
  private String forward(String collection, ContentStreamUpdateRequest request, String payload)
      throws IOException, SolrServerException {
    request.setAction(AbstractUpdateRequest.ACTION.COMMIT, false, true, true);
    UpdateResponse response = request.process(solrClient, collection);
    return "Solr accepted the "
        + payload
        + " for collection '"
        + collection
        + "' and committed it (status "
        + response.getStatus()
        + ", "
        + response.getQTime()
        + " ms)";
  }

  /**
   * Indexes markdown documents into a specified Solr collection, one array element per document.
   *
   * <p>This method serves as the primary entry point for markdown document indexing operations and
   * is exposed as an MCP tool for AI client interactions. Unlike the structured formats (JSON, CSV,
   * XML), markdown is a prose format, so searchable structure is extracted from the document
   * content itself.
   *
   * <p><strong>Field Extraction:</strong>
   *
   * <ul>
   *   <li><strong>YAML Front Matter</strong>: Each entry becomes a document field under its own
   *       name (multi-valued where applicable)
   *   <li><strong>title</strong>: From the {@code title} front matter entry, or the first level-1
   *       heading
   *   <li><strong>headings</strong>: Multi-valued field with the text of every heading (the
   *       document outline)
   *   <li><strong>content</strong>: Plain text body for full-text search (front matter excluded)
   * </ul>
   *
   * <p><strong>MCP Tool Usage:</strong>
   *
   * <p>AI clients can invoke this method with natural language requests like "index these markdown
   * documents into my_collection".
   *
   * <p><strong>Example Markdown Processing:</strong>
   *
   * <pre>{@code
   * Input:
   * ---
   * author: Jane Doe
   * ---
   * # Getting Started
   * Run the installer.
   *
   * Result: {author:"Jane Doe", title:"Getting Started",
   *          headings:["Getting Started"], content:"Getting Started\nRun the installer."}
   * }</pre>
   *
   * @param collection the name of the Solr collection to index documents into
   * @param documents the markdown documents, one string per document
   * @return a summary of the indexing result
   * @throws IOException if there are critical errors in Solr communication
   * @throws SolrServerException if Solr server encounters errors during indexing
   * @see IndexingDocumentCreator#createSchemalessDocumentsFromMarkdown(String)
   * @see #indexDocuments(String, List)
   */
  @PreAuthorize("isAuthenticated()")
  @McpTool(
      name = "index-markdown-documents",
      annotations = @McpTool.McpAnnotations(idempotentHint = true),
      description =
          """
          Index markdown documents into Solr collection, one array element per document, extracting front matter, title, headings, and body text from each. \
          Pass many documents in one call rather than one call per document. \
          Do NOT use for JSON/CSV/XML input; use index-json-documents, index-csv-documents, or index-xml-documents instead. \
          Only convert source content to markdown when there is no dedicated tool for the source format, and supply a stable 'id' in the YAML front matter when doing so.""")
  public String indexMarkdownDocuments(
      @McpToolParam(description = "Solr collection to index into") String collection,
      @McpToolParam(
              description =
                  "Markdown documents to index, one string per document, each optionally starting with YAML front matter")
          List<String> documents)
      throws IOException, SolrServerException {
    List<SolrInputDocument> schemalessDoc = new ArrayList<>();
    for (String markdown : documents) {
      schemalessDoc.addAll(indexingDocumentCreator.createSchemalessDocumentsFromMarkdown(markdown));
    }
    int successCount = indexDocuments(collection, schemalessDoc);
    return "Successfully indexed "
        + successCount
        + " of "
        + schemalessDoc.size()
        + " documents into collection '"
        + collection
        + "'";
  }

  /**
   * The parse-and-index behind {@code index-markdown-documents}, shared with {@code index-url},
   * which fetches one Markdown file as a single string.
   */
  String indexMarkdown(String collection, String markdown) throws IOException, SolrServerException {
    return indexMarkdownDocuments(collection, List.of(markdown));
  }

  /**
   * Trailing sentence for indexing tool descriptions: prepare the schema before indexing rather
   * than relying on schemaless guesses.
   */
  static final String SCHEMA_FIRST_GUIDANCE =
      "Before indexing, use get-schema and add-fields (or design-schema) "
          + "to define compatible fields. Use string with docValues for categories/facets, text_general for prose, "
          + "and explicit numeric types and multiValued settings. Do not rely on schemaless type guessing; "
          + "existing field types cannot be changed with these tools.";

  /**
   * Streams a JSON, CSV or XML document from {@code body} to Solr's own handler for its format,
   * without committing. Used by {@code index-url}, so the document is never held in memory: SolrJ
   * copies the stream into the request as it is read.
   *
   * <p>No commit is sent here because SolrJ only logs a failure to read the body and then ends the
   * upload early, which Solr can accept as a shorter but valid document. The caller checks that the
   * whole body arrived and only then calls {@link #commitStreamed}.
   *
   * <p>CSV goes to {@code /update} with {@code header=true}, as {@code index-csv-documents} sends
   * it; XML to {@code /update} after the same {@code <add>}-only check as {@code
   * index-xml-documents}; JSON to {@code /update/json/docs}, which treats each object as a document
   * (on {@code /update}, a nested object such as {@code {"set": ...}} would be read as an
   * atomic-update instruction).
   *
   * @param collection target collection
   * @param format {@code json}, {@code csv} or {@code xml}
   * @param body the document as it arrives
   * @param charset the body's charset, declared to Solr
   * @throws IOException on Solr communication failure
   * @throws SolrServerException if Solr rejects the update
   */
  void sendUncommitted(String collection, String format, InputStream body, Charset charset)
      throws IOException, SolrServerException {
    InputStream content = body;
    String handler = UPDATE_HANDLER;
    String mediaType;
    switch (format) {
      case "csv" -> mediaType = "text/csv";
      case "xml" -> {
        content = SolrUpdateXml.requireAddBlock(body);
        mediaType = "application/xml";
      }
      case "json" -> {
        handler = JSON_DOCS_HANDLER;
        mediaType = "application/json";
      }
      default -> throw new IllegalArgumentException("Unsupported streamed format: " + format);
    }
    ContentStreamUpdateRequest request = new ContentStreamUpdateRequest(handler);
    if ("csv".equals(format)) {
      request.setParam("header", "true");
    }
    InputStream stream = content;
    ContentStreamBase contentStream =
        new ContentStreamBase() {
          @Override
          public InputStream getStream() {
            return stream;
          }
        };
    contentStream.setContentType(mediaType + "; charset=" + charset.name());
    request.addContentStream(contentStream);
    request.process(solrClient, collection);
  }

  /**
   * Soft-commits what {@link #sendUncommitted} sent, keeping the documents searchable the moment
   * the tool returns, as the inline tools do.
   *
   * @param collection target collection
   * @param payload what was sent, for the message (e.g. {@code "CSV document"})
   * @param bytes how many bytes of it were streamed
   * @return Solr's acceptance; Solr's update response carries no document count
   * @throws IOException on Solr communication failure
   * @throws SolrServerException if Solr fails the commit
   */
  String commitStreamed(String collection, String payload, long bytes)
      throws IOException, SolrServerException {
    UpdateResponse response = solrClient.commit(collection, false, true, true);
    return "Solr accepted the "
        + payload
        + " ("
        + bytes
        + " bytes) for collection '"
        + collection
        + "' and committed it (status "
        + response.getStatus()
        + ", "
        + response.getQTime()
        + " ms)";
  }

  /**
   * Maximum number of distinct field names listed in an indexing response before the remainder is
   * elided.
   */
  private static final int MAX_REPORTED_FIELDS = 50;

  /**
   * Summarizes the field names that were indexed. Nested JSON objects are flattened with
   * underscores, so the indexed names can differ from the input; reporting them lets MCP clients
   * query the right fields.
   *
   * @param documents the documents that were submitted for indexing
   * @return a sentence listing the distinct indexed field names, or an empty string if there are
   *     none
   */
  private static String describeIndexedFields(List<SolrInputDocument> documents) {
    Set<String> fieldNames =
        documents.stream()
            .flatMap(document -> document.getFieldNames().stream())
            .collect(Collectors.toCollection(TreeSet::new));
    if (fieldNames.isEmpty()) {
      return "";
    }
    String listed =
        fieldNames.stream().limit(MAX_REPORTED_FIELDS).collect(Collectors.joining(", "));
    String elided =
        fieldNames.size() > MAX_REPORTED_FIELDS
            ? " and " + (fieldNames.size() - MAX_REPORTED_FIELDS) + " more"
            : "";
    return ". Indexed field names: " + listed + elided;
  }

  /**
   * Indexes documents into a Solr collection in one update request that also carries the soft
   * commit, as {@link #forward} does for CSV and XML, so the documents are searchable when this
   * returns.
   *
   * <p>If Solr rejects the request with a 400 (a document with an unknown field or a value of the
   * wrong type), the documents are retried one at a time so the valid ones are still indexed, then
   * committed. Any other failure (unknown collection, auth, 5xx, Solr unreachable) would fail every
   * retry the same way, so it propagates unchanged.
   *
   * @param collection the name of the Solr collection to index into
   * @param documents the documents to index
   * @return the number of documents successfully indexed
   * @throws SolrServerException if Solr cannot be reached or the commit fails
   * @throws IOException if there are I/O errors during communication
   */
  public int indexDocuments(String collection, List<SolrInputDocument> documents)
      throws SolrServerException, IOException {
    UpdateRequest request = new UpdateRequest();
    request.add(documents);
    request.setAction(AbstractUpdateRequest.ACTION.COMMIT, false, true, true);
    try {
      request.process(solrClient, collection);
      return documents.size();
    } catch (SolrException e) {
      if (e.code() != SolrException.ErrorCode.BAD_REQUEST.code) {
        throw e;
      }
      logger.warn("Solr rejected the batch, retrying documents individually", e);
    }

    int successCount = 0;
    for (SolrInputDocument doc : documents) {
      try {
        solrClient.add(collection, doc);
        successCount++;
      } catch (SolrException e) {
        logger.debug("Failed to index individual document", e);
      }
    }
    solrClient.commit(collection, false, true, true);
    return successCount;
  }

  /**
   * Maps an input-format keyword to the canonical format name, the MCP tool, and the payload
   * parameter for that format.
   *
   * @param format canonical format name, so the prompt reads "markdown" even when the caller passed
   *     the {@code md} alias
   * @param name the MCP tool that indexes this format
   * @param paramName the tool's payload parameter name
   * @param payload prose describing what to pass for {@code paramName}
   */
  private record IndexTool(String format, String name, String paramName, String payload) {}

  private static IndexTool resolveIndexTool(String format) {
    String normalized = format.trim().toLowerCase(Locale.ROOT);
    return switch (normalized) {
      case "json" ->
          new IndexTool(
              "json",
              "index-json-documents",
              "documents",
              "the documents as a JSON array of objects, not as a string");
      case "csv" -> new IndexTool("csv", "index-csv-documents", "csv", "the CSV text");
      case "xml" -> new IndexTool("xml", "index-xml-documents", "xml", "the XML text");
      case "markdown", "md" ->
          new IndexTool(
              "markdown",
              "index-markdown-documents",
              "documents",
              "the markdown documents, one string per document, each optionally starting with YAML front matter");
      default ->
          throw new IllegalArgumentException(
              "format must be one of json/csv/xml/markdown, got: " + format);
    };
  }

  /**
   * MCP prompt that guides the client through indexing documents: verify the target schema, pick
   * the right indexing tool for the input format, and confirm the result.
   *
   * @param collection target Solr collection name
   * @param format document format; one of {@code json}, {@code csv}, or {@code xml}
   * @param sample optional small sample of the input document(s) to ground field-shape decisions;
   *     may be {@code null} or blank
   * @return the prompt text instructing the model how to index the documents
   */
  @PreAuthorize("isAuthenticated()")
  @McpPrompt(
      name = PromptNames.INDEX_DATA,
      title = "Index documents into a Solr collection",
      description = PromptNames.INDEX_DATA_DESCRIPTION)
  public GetPromptResult indexDataPrompt(
      @McpArg(name = "collection", description = "Target Solr collection name", required = true)
          String collection,
      @McpArg(
              name = "format",
              description = "Document format: 'json', 'csv', 'xml', or 'markdown'",
              required = true)
          String format,
      @McpArg(
              name = "sample",
              description =
                  "Optional small sample of the input document(s) to ground field-shape decisions",
              required = false)
          @Nullable String sample) {
    IndexTool indexTool = resolveIndexTool(format);
    String sampleSection =
        PromptText.optionalCodeBlock(
            sample,
            "Sample input:",
            "No sample was provided. If the user has not pasted the documents yet, ask for them (or a representative subset) before indexing.");
    return McpResults.prompt(
        PromptNames.INDEX_DATA_DESCRIPTION,
        Role.USER,
        """
				You are indexing %s data into collection `%s` via MCP tools. Work incrementally and
				verify after each step.

				1. Confirm the schema is ready.
				   - Call `get-schema` on `%s`. Confirm the fields the input references exist with
				     compatible types. If fields are missing or typed wrong, pause and run the
				     `design-schema` prompt to add them — indexing into a collection without the right
				     fields either fails or silently falls back to schemaless behavior, which can
				     pollute the configset.

				2. Inspect the input.
				%s

				3. Index the documents.
				   - If the data is reachable at an http(s) URL, prefer `index-url` with `collection` and
				     `url`, whatever its size; optionally override the detected `format`. The URL is
				     fetched by the MCP server, so it must be reachable from the server's network and its
				     host must be on the server's allow-list (GitHub raw content by default).
				   - If the data is a file on the user's machine that is too large to paste, do not push
				     it through this conversation. Give the user this
				     command to run where the file is, with their collection name and Solr URL filled
				     in, then continue with step 4:
				     `bin/solr post -c <collection> <file>`
				     or `curl -X POST '<solr-url>/<collection>/update?commit=true' -H 'Content-Type: application/json' --data-binary @<file>`
				     (use `Content-Type: text/csv` or `application/xml` for those formats).
				   - Otherwise, for small pasted or attached data, call `%s` with `collection=%s` and
				     `%s=<%s>`. Use one path only; do not also send inline data after a successful URL
				     call.
				   - The tool commits at the end. For JSON and markdown the return value is the count
				     of successfully indexed documents; for CSV and XML it confirms that Solr accepted
				     the whole payload, and step 4 is where you learn the count.
				   - On error, read the message carefully: an "unknown field" error means the schema is
				     missing a field — go back to step 1 and run `design-schema`. A parse error means
				     the input format does not match the chosen tool — fix the payload and retry.

				4. Verify the count.
				   - Call `check-health` on `%s` and confirm the reported doc count increased by the
				     expected amount, OR call `search` with `query=*:*` and `rows=0` and read
				     `numFound`.

				Next step suggestion: once data is indexed, the `search-collection` prompt drives
				searching it.
				"""
            .formatted(
                indexTool.format(),
                collection,
                collection,
                sampleSection,
                indexTool.name(),
                collection,
                indexTool.paramName(),
                indexTool.payload(),
                collection));
  }
}
