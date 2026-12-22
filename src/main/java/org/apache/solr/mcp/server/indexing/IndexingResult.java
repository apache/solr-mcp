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

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What an indexing tool reports after Solr accepted and committed the input.
 *
 * <p>A failed call throws and never produces this result, so there is no {@code success} flag.
 *
 * <p>The counts and field names are present only for the document path, where the server converts
 * the input into Solr documents itself (JSON and Markdown), and then all four are present. On the
 * content-stream path (CSV and XML, and JSON that {@code index-url} streams) the payload goes to
 * Solr unchanged, and Solr's update response carries no document count, so all four are absent.
 *
 * @param collection the collection the documents were indexed into
 * @param format the input format of the call
 * @param documentsSubmitted the number of documents the input produced; absent on the
 *     content-stream path
 * @param documentsIndexed the number of documents Solr accepted, at least 1 when any were submitted
 *     (a call whose documents Solr all rejected fails instead); lower than {@code
 *     documentsSubmitted} when Solr rejected some documents individually; absent on the
 *     content-stream path
 * @param fieldNames the distinct field names of the documents Solr accepted, as indexed (nested
 *     JSON objects flattened with underscores), in sort order. At most 50 names are listed, the
 *     first 50 in sort order, to keep the result small; {@code fieldCount} tells whether the list
 *     was cut short. Absent on the content-stream path
 * @param fieldCount how many distinct field names the accepted documents have; larger than the size
 *     of {@code fieldNames} when the list was cut short. Absent on the content-stream path
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IndexingResult(
    String collection,
    Format format,
    @Nullable Integer documentsSubmitted,
    @Nullable Integer documentsIndexed,
    @Nullable List<String> fieldNames,
    @Nullable Integer fieldCount) {

  /**
   * Checks that the result has one of its two legal shapes, and copies {@code fieldNames} so the
   * result cannot change after it is built.
   *
   * @throws IllegalArgumentException if only some of the counts and field names are present, if
   *     {@code documentsIndexed} is negative or larger than {@code documentsSubmitted}, or if
   *     {@code fieldNames} holds more names than {@code fieldCount}
   */
  public IndexingResult {
    if (documentsSubmitted != null
        && documentsIndexed != null
        && fieldNames != null
        && fieldCount != null) {
      if (documentsIndexed < 0 || documentsIndexed > documentsSubmitted) {
        throw new IllegalArgumentException(
            "documentsIndexed must be between 0 and documentsSubmitted, got "
                + documentsIndexed
                + " of "
                + documentsSubmitted);
      }
      if (fieldNames.size() > fieldCount) {
        throw new IllegalArgumentException(
            "fieldNames holds " + fieldNames.size() + " names but fieldCount is " + fieldCount);
      }
      fieldNames = List.copyOf(fieldNames);
    } else if (documentsSubmitted != null
        || documentsIndexed != null
        || fieldNames != null
        || fieldCount != null) {
      throw new IllegalArgumentException(
          """
          documentsSubmitted, documentsIndexed, fieldNames and fieldCount must all be present \
          or all be absent""");
    }
  }

  /**
   * The input format of an indexing call, and the tool and payload parameter the {@code index-data}
   * prompt names for it.
   *
   * <p>The constants are lowercase because their names are the JSON values. Jackson writes an enum
   * by its name, and Spring AI's output-schema generator lists the constants by their Java names,
   * so lowercase names keep the serialized value and the published schema the same without extra
   * annotations. The tool names are the constants the {@code @McpTool} annotations use, so renaming
   * a tool cannot leave the prompt pointing at a tool that no longer exists.
   */
  @SuppressWarnings("java:S115")
  public enum Format {
    /** A JSON array of objects, indexed on the document path. */
    json(
        IndexingService.INDEX_JSON_TOOL,
        "documents",
        "the documents as a JSON array of objects, not as a string"),
    /** CSV text, streamed to Solr's CSV update handler on the content-stream path. */
    csv(IndexingService.INDEX_CSV_TOOL, "csv", "the CSV text"),
    /** A Solr update XML {@code <add>} block, streamed to Solr on the content-stream path. */
    xml(IndexingService.INDEX_XML_TOOL, "xml", "the XML text"),
    /** Markdown documents, indexed on the document path. */
    markdown(
        IndexingService.INDEX_MARKDOWN_TOOL,
        "documents",
        "the markdown documents, one string per document, each optionally starting with YAML front matter");

    /** Alias {@link #parse} accepts for {@link #markdown}. */
    private static final String MARKDOWN_ALIAS = "md";

    private final String toolName;
    private final String paramName;
    private final String payload;

    /**
     * @param toolName the MCP tool that indexes this format
     * @param paramName the tool's payload parameter name, which is the Java parameter name the MCP
     *     input schema is generated from
     * @param payload prose describing what to pass for {@code paramName}
     */
    Format(String toolName, String paramName, String payload) {
      this.toolName = toolName;
      this.paramName = paramName;
      this.payload = payload;
    }

    String toolName() {
      return toolName;
    }

    String paramName() {
      return paramName;
    }

    String payload() {
      return payload;
    }

    /**
     * Resolves a format keyword, ignoring case and surrounding whitespace; {@code md} is {@link
     * #markdown}.
     *
     * @param format the keyword the caller passed
     * @return the format
     * @throws IllegalArgumentException if {@code format} names no supported format
     */
    static Format parse(String format) {
      String normalized = format.trim().toLowerCase(Locale.ROOT);
      String keyword = MARKDOWN_ALIAS.equals(normalized) ? markdown.name() : normalized;
      return Arrays.stream(values())
          .filter(candidate -> candidate.name().equals(keyword))
          .findFirst()
          .orElseThrow(
              () ->
                  new IllegalArgumentException(
                      "format must be one of "
                          + Arrays.stream(values())
                              .map(Format::name)
                              .collect(Collectors.joining("/"))
                          + ", got: "
                          + format));
    }
  }
}
