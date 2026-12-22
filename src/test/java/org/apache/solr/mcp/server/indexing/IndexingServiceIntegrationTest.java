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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.request.CollectionAdminRequest;
import org.apache.solr.client.solrj.request.SolrQuery;
import org.apache.solr.client.solrj.request.schema.SchemaRequest;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.mcp.server.TestDocuments;
import org.apache.solr.mcp.server.TestcontainersConfiguration;
import org.apache.solr.mcp.server.indexing.documentcreator.DocumentProcessingException;
import org.apache.solr.mcp.server.indexing.documentcreator.IndexingDocumentCreator;
import org.apache.solr.mcp.server.search.SearchResponse;
import org.apache.solr.mcp.server.search.SearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Integration tests for IndexingService using a real Solr instance via Testcontainers. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Tag("integration")
@Testcontainers(disabledWithoutDocker = true)
class IndexingServiceIntegrationTest {

  private static final String COLLECTION_NAME = "indexing_test_" + System.currentTimeMillis();

  /** A {@code pint} field, so a non-numeric value makes Solr reject that one document. */
  private static final String PAGES_FIELD = "pages";

  private static boolean initialized = false;
  @Autowired private IndexingDocumentCreator indexingDocumentCreator;
  @Autowired private IndexingService indexingService;
  @Autowired private SearchService searchService;
  @Autowired private SolrClient solrClient;

  @BeforeEach
  void setUp() throws Exception {

    if (!initialized) {
      // Create collection
      CollectionAdminRequest.Create createRequest =
          CollectionAdminRequest.createCollection(COLLECTION_NAME, "_default", 1, 1);
      createRequest.process(solrClient);
      new SchemaRequest.AddField(
              Map.of("name", PAGES_FIELD, "type", "pint", "stored", true, "indexed", true))
          .process(solrClient, COLLECTION_NAME);
      initialized = true;
    }
  }

  @Test
  void testCreateSchemalessDocumentsFromJson() {
    // Test JSON string
    String json =
        """
				[
				  {
				    "id": "test001",
				    "cat": ["book"],
				    "name": ["Test Book 1"],
				    "price": [9.99],
				    "inStock": [true],
				    "author": ["Test Author"],
				    "series_t": "Test Series",
				    "sequence_i": 1,
				    "genre_s": "test"
				  }
				]
				""";

    // Create documents
    List<SolrInputDocument> documents =
        indexingDocumentCreator.createSchemalessDocumentsFromJson(json);

    // Verify documents were created correctly
    assertNotNull(documents);
    assertEquals(1, documents.size());

    SolrInputDocument doc = documents.getFirst();
    assertEquals("test001", doc.getFieldValue("id"));

    // Check field values - they might be stored directly or as collections
    Object nameValue = doc.getFieldValue("name");
    if (nameValue instanceof List<?> nameValues) {
      assertEquals("Test Book 1", nameValues.getFirst());
    } else {
      assertEquals("Test Book 1", nameValue);
    }

    Object priceValue = doc.getFieldValue("price");
    if (priceValue instanceof List<?> priceValues) {
      assertEquals(9.99, priceValues.getFirst());
    } else {
      assertEquals(9.99, priceValue);
    }

    Object inStockValue = doc.getFieldValue("inStock");
    // Check if inStock field exists
    if (inStockValue != null) {
      if (inStockValue instanceof List<?> inStockValues) {
        assertEquals(true, inStockValues.getFirst());
      } else {
        assertEquals(true, inStockValue);
      }
    }

    Object authorValue = doc.getFieldValue("author");
    if (authorValue instanceof List<?> authorValues) {
      assertEquals("Test Author", authorValues.getFirst());
    } else {
      assertEquals("Test Author", authorValue);
    }

    assertEquals("Test Series", doc.getFieldValue("series_t"));
    assertEquals(1, doc.getFieldValue("sequence_i"));
    assertEquals("test", doc.getFieldValue("genre_s"));
  }

  @Test
  void indexJsonDocuments_reportsFieldNamesAsIndexed() {
    String json =
        """
				[
				  {
				    "id": "names001",
				    "User-Name": "Jane Doe",
				    "product": {"price": 9.99}
				  }
				]
				""";

    IndexingResult result =
        indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Names are kept as given; nested objects are flattened with underscores,
    // which is why the result lists the indexed names.
    assertEquals(
        new IndexingResult(
            COLLECTION_NAME,
            IndexingResult.Format.json,
            1,
            1,
            List.of("User-Name", "id", "product_price"),
            3),
        result);
  }

  @Test
  void indexJsonDocuments_whenSolrRejectsSomeDocuments_reportsTheAcceptedOnes() throws Exception {
    String json =
        """
				[
				  {"id": "rejected-001", "title": "One", "pages": 120},
				  {"id": "rejected-002", "title": "Two", "pages": "many", "colour": "red"},
				  {"id": "rejected-003", "title": "Three", "pages": 90},
				  {"id": "rejected-004", "title": "Four", "pages": "lots", "colour": "blue"},
				  {"id": "rejected-005", "title": "Five"}
				]
				""";

    IndexingResult result =
        indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // the two documents with a non-numeric pint value are rejected, and only they carry
    // `colour`, so it is not among the field names of the indexed documents
    assertEquals(
        new IndexingResult(
            COLLECTION_NAME,
            IndexingResult.Format.json,
            5,
            3,
            List.of("id", PAGES_FIELD, "title"),
            3),
        result);
    assertEquals(
        3,
        solrClient
            .query(COLLECTION_NAME, new SolrQuery("id:rejected-*"))
            .getResults()
            .getNumFound());
  }

  @Test
  void indexJsonDocuments_whenSolrRejectsEveryDocument_fails() {
    String json =
        """
				[
				  {"id": "all-rejected-001", "pages": "many"},
				  {"id": "all-rejected-002", "pages": "lots"}
				]
				""";

    List<Map<String, Object>> documents = TestDocuments.json(json);

    IllegalArgumentException failure =
        assertThrows(
            IllegalArgumentException.class,
            () -> indexingService.indexJsonDocuments(COLLECTION_NAME, documents));

    assertEquals(IndexingService.EVERY_DOCUMENT_REJECTED, failure.getMessage());
  }

  @Test
  void indexMarkdownDocuments_indexesOneDocumentPerArrayElement() throws Exception {
    List<String> documents =
        List.of(
            "---\nid: md-array-001\n---\n# First\n\nThe first document.\n",
            "---\nid: md-array-002\n---\n# Second\n\nThe second document.\n",
            "---\nid: md-array-003\n---\n# Third\n\nThe third document.\n");

    IndexingResult result = indexingService.indexMarkdownDocuments(COLLECTION_NAME, documents);

    assertEquals(3, result.documentsSubmitted());
    assertEquals(3, result.documentsIndexed());
    assertEquals(
        3,
        solrClient
            .query(COLLECTION_NAME, new SolrQuery("id:md-array-*"))
            .getResults()
            .getNumFound());
  }

  @Test
  void testIndexJsonDocuments() {

    // Test JSON string with multiple documents
    String json =
        """
				[
				  {
				    "id": "test002",
				    "cat": ["book"],
				    "name": ["Test Book 2"],
				    "price": [19.99],
				    "inStock": [true],
				    "author": ["Test Author 2"],
				    "genre_s": "scifi"
				  },
				  {
				    "id": "test003",
				    "cat": ["book"],
				    "name": ["Test Book 3"],
				    "price": [29.99],
				    "inStock": [false],
				    "author": ["Test Author 3"],
				    "genre_s": "fantasy"
				  }
				]
				""";

    // Index documents
    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Verify documents were indexed by searching for them
    SearchResponse result =
        searchService.search(
            COLLECTION_NAME, "id:test002 OR id:test003", null, null, null, null, null);

    assertNotNull(result);
    List<SearchResponse.SearchHit> documents = result.documents();
    assertEquals(2, documents.size());

    // Verify specific document fields
    boolean foundBook2 = false;
    boolean foundBook3 = false;

    for (SearchResponse.SearchHit hit : documents) {
      String id = hit.id();
      Map<String, Object> book = hit.fields();

      if (id.equals("test002")) {
        foundBook2 = true;

        // Handle name field
        Object nameValue = book.get("name");
        if (nameValue instanceof List<?> nameValues) {
          assertEquals("Test Book 2", nameValues.getFirst());
        } else {
          assertEquals("Test Book 2", nameValue);
        }

        // Handle author field
        Object authorValue = book.get("author");
        if (authorValue instanceof List<?> authorValues) {
          assertEquals("Test Author 2", authorValues.getFirst());
        } else {
          assertEquals("Test Author 2", authorValue);
        }

        // Handle genre field
        Object genreValue = book.get("genre_s");
        if (genreValue instanceof List<?> genreValues) {
          assertEquals("scifi", genreValues.getFirst());
        } else {
          assertEquals("scifi", genreValue);
        }
      } else if (id.equals("test003")) {
        foundBook3 = true;

        // Handle name field
        Object nameValue = book.get("name");
        if (nameValue instanceof List<?> nameValues) {
          assertEquals("Test Book 3", nameValues.getFirst());
        } else {
          assertEquals("Test Book 3", nameValue);
        }

        // Handle author field
        Object authorValue = book.get("author");
        if (authorValue instanceof List<?> authorValues) {
          assertEquals("Test Author 3", authorValues.getFirst());
        } else {
          assertEquals("Test Author 3", authorValue);
        }

        // Handle genre field
        Object genreValue = book.get("genre_s");
        if (genreValue instanceof List<?> genreValues) {
          assertEquals("fantasy", genreValues.getFirst());
        } else {
          assertEquals("fantasy", genreValue);
        }
      }
    }

    assertTrue(foundBook2, "Book 2 should be found in search results");
    assertTrue(foundBook3, "Book 3 should be found in search results");
  }

  @Test
  void testIndexJsonDocumentsWithNestedObjects() {

    // Test JSON string with nested objects
    String json =
        """
				[
				  {
				    "id": "test004",
				    "cat": ["book"],
				    "name": ["Test Book 4"],
				    "price": [39.99],
				    "details": {
				      "publisher": "Test Publisher",
				      "year": 2023,
				      "edition": 1
				    },
				    "author": ["Test Author 4"]
				  }
				]
				""";

    // Index documents
    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Verify documents were indexed by searching for them
    SearchResponse result =
        searchService.search(COLLECTION_NAME, "id:test004", null, null, null, null, null);

    assertNotNull(result);
    List<SearchResponse.SearchHit> documents = result.documents();
    assertEquals(1, documents.size());

    assertEquals("test004", documents.getFirst().id());
    Map<String, Object> book = documents.getFirst().fields();

    // Handle name field
    Object nameValue = book.get("name");
    if (nameValue instanceof List<?> nameValues) {
      assertEquals("Test Book 4", nameValues.getFirst());
    } else {
      assertEquals("Test Book 4", nameValue);
    }

    // Check that nested fields were flattened with underscore prefix
    assertNotNull(book.get("details_publisher"));
    Object publisherValue = book.get("details_publisher");
    if (publisherValue instanceof List<?> publisherValues) {
      assertEquals("Test Publisher", publisherValues.getFirst());
    } else {
      assertEquals("Test Publisher", publisherValue);
    }

    assertNotNull(book.get("details_year"));
    Object yearValue = book.get("details_year");
    if (yearValue instanceof List<?> yearValues) {
      assertEquals(2023, ((Number) yearValues.getFirst()).intValue());
    } else if (yearValue instanceof Number yearNumber) {
      assertEquals(2023, yearNumber.intValue());
    } else {
      assertEquals("2023", yearValue.toString());
    }
  }

  @Test
  void testFieldNamesAreUsedAsGiven() {
    String json =
        """
				[
				  {
				    "id": "test005",
				    "first-name": "Value with hyphen",
				    "product.price": "Value with dot",
				    "Title": "Value with uppercase"
				  }
				]
				""";

    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    SearchResponse result =
        searchService.search(COLLECTION_NAME, "id:test005", null, null, null, null, null);
    assertEquals(1, result.documents().size());
    Map<String, Object> doc = result.documents().getFirst().fields();

    // Solr accepts these names as they are; field names are case-sensitive
    assertEquals("Value with hyphen", getFieldValue(doc, "first-name"));
    assertEquals("Value with dot", getFieldValue(doc, "product.price"));
    assertEquals("Value with uppercase", getFieldValue(doc, "Title"));
    assertNull(doc.get("title"));
  }

  @Test
  void testDeeplyNestedJsonStructures() {

    // Test JSON string with deeply nested objects (3+ levels)
    String json =
        """
				[
				  {
				    "id": "nested001",
				    "title": "Deeply nested document",
				    "metadata": {
				      "publication": {
				        "publisher": {
				          "name": "Deep Nest Publishing",
				          "location": {
				            "city": "Nestville",
				            "country": "Nestland",
				            "coordinates": {
				              "latitude": 42.123,
				              "longitude": -71.456
				            }
				          }
				        },
				        "year": 2023,
				        "edition": {
				          "number": 1,
				          "type": "First Edition",
				          "notes": {
				            "condition": "New",
				            "availability": "Limited"
				          }
				        }
				      },
				      "classification": {
				        "primary": "Test",
				        "secondary": {
				          "category": "Nested",
				          "subcategory": "Deep"
				        }
				      }
				    }
				  }
				]
				""";

    // Index documents
    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Verify documents were indexed by searching for them
    SearchResponse result =
        searchService.search(COLLECTION_NAME, "id:nested001", null, null, null, null, null);

    assertNotNull(result);
    List<SearchResponse.SearchHit> documents = result.documents();
    assertEquals(1, documents.size());

    Map<String, Object> doc = documents.getFirst().fields();

    // Check that deeply nested fields were flattened with underscore prefix
    // Level 1
    assertNotNull(doc.get("metadata_publication_publisher_name"));
    assertEquals("Deep Nest Publishing", getFieldValue(doc, "metadata_publication_publisher_name"));

    // Level 2
    assertNotNull(doc.get("metadata_publication_publisher_location_city"));
    assertEquals("Nestville", getFieldValue(doc, "metadata_publication_publisher_location_city"));

    // Level 3
    assertNotNull(doc.get("metadata_publication_publisher_location_coordinates_latitude"));
    assertEquals(
        42.123,
        ((Number)
                getFieldValue(doc, "metadata_publication_publisher_location_coordinates_latitude"))
            .doubleValue(),
        0.001);

    // Check other branches of the nested structure
    assertNotNull(doc.get("metadata_publication_edition_notes_condition"));
    assertEquals("New", getFieldValue(doc, "metadata_publication_edition_notes_condition"));

    assertNotNull(doc.get("metadata_classification_secondary_subcategory"));
    assertEquals("Deep", getFieldValue(doc, "metadata_classification_secondary_subcategory"));
  }

  private Object getFieldValue(Map<String, Object> doc, String fieldName) {
    Object value = doc.get(fieldName);
    if (value instanceof List<?> values) {
      return values.getFirst();
    }
    return value;
  }

  @Test
  void testSpecialCharactersInFieldNames() {

    // Test JSON string with field names containing various special characters
    String json =
        """
				[
				  {
				    "id": "special_fields_001",
				    "field@with@at": "Value with @ symbols",
				    "field#with#hash": "Value with # symbols",
				    "field$with$dollar": "Value with $ symbols",
				    "field%with%percent": "Value with % symbols",
				    "field^with^caret": "Value with ^ symbols",
				    "field&with&ampersand": "Value with & symbols",
				    "field*with*asterisk": "Value with * symbols",
				    "field(with)parentheses": "Value with parentheses",
				    "field[with]brackets": "Value with brackets",
				    "field{with}braces": "Value with braces",
				    "field+with+plus": "Value with + symbols",
				    "field=with=equals": "Value with = symbols",
				    "field:with:colon": "Value with : symbols",
				    "field;with;semicolon": "Value with ; symbols",
				    "field'with'quotes": "Value with ' symbols",
				    "field\\"with\\"doublequotes": "Value with \\" symbols",
				    "field<with>anglebrackets": "Value with angle brackets",
				    "field,with,commas": "Value with , symbols",
				    "field?with?question": "Value with ? symbols",
				    "field/with/slashes": "Value with / symbols",
				    "field\\\\with\\\\backslashes": "Value with \\\\ symbols",
				    "field|with|pipes": "Value with | symbols",
				    "field`with`backticks": "Value with ` symbols",
				    "field~with~tildes": "Value with ~ symbols"
				  }
				]
				""";

    // Index documents
    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Verify documents were indexed by searching for them
    SearchResponse result =
        searchService.search(
            COLLECTION_NAME, "id:special_fields_001", null, null, null, null, null);

    assertNotNull(result);
    List<SearchResponse.SearchHit> documents = result.documents();
    assertEquals(1, documents.size());

    Map<String, Object> doc = documents.getFirst().fields();

    // The server sends these names as given; Solr's schemaless update chain
    // (the _default configset) replaces the special characters with underscores
    assertNotNull(doc.get("field_with_at"));
    assertEquals("Value with @ symbols", getFieldValue(doc, "field_with_at"));

    assertNotNull(doc.get("field_with_hash"));
    assertEquals("Value with # symbols", getFieldValue(doc, "field_with_hash"));

    assertNotNull(doc.get("field_with_dollar"));
    assertEquals("Value with $ symbols", getFieldValue(doc, "field_with_dollar"));

    assertNotNull(doc.get("field_with_percent"));
    assertEquals("Value with % symbols", getFieldValue(doc, "field_with_percent"));

    assertNotNull(doc.get("field_with_caret"));
    assertEquals("Value with ^ symbols", getFieldValue(doc, "field_with_caret"));

    assertNotNull(doc.get("field_with_ampersand"));
    assertEquals("Value with & symbols", getFieldValue(doc, "field_with_ampersand"));

    assertNotNull(doc.get("field_with_asterisk"));
    assertEquals("Value with * symbols", getFieldValue(doc, "field_with_asterisk"));

    assertNotNull(doc.get("field_with_parentheses"));
    assertEquals("Value with parentheses", getFieldValue(doc, "field_with_parentheses"));

    assertNotNull(doc.get("field_with_brackets"));
    assertEquals("Value with brackets", getFieldValue(doc, "field_with_brackets"));

    assertNotNull(doc.get("field_with_braces"));
    assertEquals("Value with braces", getFieldValue(doc, "field_with_braces"));
  }

  @Test
  void testArraysOfObjects() {

    // Test JSON string with arrays of objects
    String json =
        """
				[
				  {
				    "id": "array_objects_001",
				    "title": "Document with arrays of objects",
				    "authors": [
				      {
				        "name": "Author One",
				        "email": "author1@example.com",
				        "affiliation": "University A"
				      },
				      {
				        "name": "Author Two",
				        "email": "author2@example.com",
				        "affiliation": "University B"
				      }
				    ],
				    "reviews": [
				      {
				        "reviewer": "Reviewer A",
				        "rating": 4,
				        "comments": "Good document"
				      },
				      {
				        "reviewer": "Reviewer B",
				        "rating": 5,
				        "comments": "Excellent document"
				      },
				      {
				        "reviewer": "Reviewer C",
				        "rating": 3,
				        "comments": "Average document"
				      }
				    ],
				    "keywords": ["arrays", "objects", "testing"]
				  }
				]
				""";

    // Index documents
    indexingService.indexJsonDocuments(COLLECTION_NAME, TestDocuments.json(json));

    // Verify documents were indexed by searching for them
    SearchResponse result =
        searchService.search(COLLECTION_NAME, "id:array_objects_001", null, null, null, null, null);

    assertNotNull(result);
    List<SearchResponse.SearchHit> documents = result.documents();
    assertEquals(1, documents.size());

    Map<String, Object> doc = documents.getFirst().fields();

    // Check that the document was indexed correctly
    assertEquals("array_objects_001", documents.getFirst().id());
    assertEquals("Document with arrays of objects", getFieldValue(doc, "title"));

    // Check that the arrays of primitive values were indexed correctly
    Object keywordsObj = doc.get("keywords");
    if (keywordsObj instanceof List<?> keywords) {
      assertEquals(3, keywords.size());
      assertTrue(keywords.contains("arrays"));
      assertTrue(keywords.contains("objects"));
      assertTrue(keywords.contains("testing"));
    }

    // For arrays of objects, the IndexingService should flatten them with field
    // names
    // that include the array name and the object field name
    // We can't directly access the array elements, but we can check if the
    // flattened fields
    // exist

    // Check for flattened author fields
    // Note: The current implementation in IndexingService.java doesn't handle
    // arrays of objects
    // in a way that preserves the array structure. It skips object items in arrays
    // (line
    // 68-70).
    // This test is checking the current behavior, which may need improvement in the
    // future.

    // Check for flattened review fields
    // Same note as above applies here
  }

  @Test
  void testNonArrayJsonInput() {
    // Test JSON string that is not an array but a single object
    String json =
        """
				{
				  "id": "single_object_001",
				  "title": "Single Object Document",
				  "author": "Test Author",
				  "year": 2023
				}
				""";

    // Create documents
    List<SolrInputDocument> documents =
        indexingDocumentCreator.createSchemalessDocumentsFromJson(json);

    // A bare object is indexed as a single document. This previously returned
    // an empty list, so indexing one object silently indexed nothing and still
    // reported success.
    assertNotNull(documents);
    assertEquals(1, documents.size());
    assertEquals("single_object_001", documents.getFirst().getFieldValue("id"));
  }

  @Test
  void testConvertJsonValueTypes() {
    // Test JSON with different value types
    String json =
        """
				[
				  {
				    "id": "value_types_001",
				    "boolean_value": true,
				    "int_value": 42,
				    "double_value": 3.14159,
				    "long_value": 9223372036854775807,
				    "text_value": "This is a text value"
				  }
				]
				""";

    // Create documents
    List<SolrInputDocument> documents =
        indexingDocumentCreator.createSchemalessDocumentsFromJson(json);

    // Verify documents were created correctly
    assertNotNull(documents);
    assertEquals(1, documents.size());

    SolrInputDocument doc = documents.getFirst();
    assertEquals("value_types_001", doc.getFieldValue("id"));

    // Verify each value type was converted correctly
    assertEquals(true, doc.getFieldValue("boolean_value"));
    assertEquals(42, doc.getFieldValue("int_value"));
    assertEquals(3.14159, doc.getFieldValue("double_value"));
    assertEquals(9223372036854775807L, doc.getFieldValue("long_value"));
    assertEquals("This is a text value", doc.getFieldValue("text_value"));
  }

  @Test
  void testDirectFieldNamesAreUsedAsGiven() {
    String json =
        """
				[
				  {
				    "id": "field_names_001",
				    "field-with-hyphens": "Value 1",
				    "field with spaces": "Value 2",
				    "UPPERCASE_FIELD": "Value 3",
				    "nested": {"Inner-Key": "Value 4"}
				  }
				]
				""";

    SolrInputDocument doc =
        indexingDocumentCreator.createSchemalessDocumentsFromJson(json).getFirst();

    assertEquals("Value 1", doc.getFieldValue("field-with-hyphens"));
    assertEquals("Value 2", doc.getFieldValue("field with spaces"));
    assertEquals("Value 3", doc.getFieldValue("UPPERCASE_FIELD"));
    assertEquals("Value 4", doc.getFieldValue("nested_Inner-Key"));
  }

  @Test
  void indexCsvDocuments_goesThroughSolrsCsvHandlerWithColumnNamesAsGiven() throws Exception {
    IndexingResult result =
        indexingService.indexCsvDocuments(
            COLLECTION_NAME,
            """
				id,Title,genres,genres,imdb_rating
				csv-001,Alpha,Drama,Comedy,8.7
				csv-002,Beta,Horror,,7.1
				""");

    assertEquals(
        new IndexingResult(COLLECTION_NAME, IndexingResult.Format.csv, null, null, null, null),
        result);
    var alpha =
        solrClient.query(COLLECTION_NAME, new SolrQuery("id:csv-001")).getResults().getFirst();
    assertEquals(
        "Alpha", alpha.getFirstValue("Title"), "the header name is used as given, not lower-cased");
    assertEquals(List.of("Drama", "Comedy"), alpha.getFieldValues("genres"));
    var beta =
        solrClient.query(COLLECTION_NAME, new SolrQuery("id:csv-002")).getResults().getFirst();
    assertEquals(List.of("Horror"), beta.getFieldValues("genres"));
  }

  /**
   * The JDK parser that checks the payload misses the end of a CDATA section at {@code ]]]>} when
   * the document declares XML 1.1, so it reads the command as text; Solr's Woodstox parser reads an
   * element and runs it. Solr runs commands as it streams, so the document must survive, whatever
   * the call returns.
   */
  @Test
  void indexXmlDocuments_commandOnlySolrsParserSeesDeletesNothing() throws Exception {
    indexingService.indexXmlDocuments(
        COLLECTION_NAME, "<add><doc><field name='id'>xml-survivor</field></doc></add>");

    indexingService.indexXmlDocuments(
        COLLECTION_NAME,
        "<?xml version='1.1'?><add><![CDATA[]]]>"
            + "<delete><id>xml-survivor</id></delete>]]></add>");

    solrClient.commit(COLLECTION_NAME);
    assertEquals(
        1,
        solrClient
            .query(COLLECTION_NAME, new SolrQuery("id:xml-survivor"))
            .getResults()
            .getNumFound());
  }

  /** The payload is rewritten before it is sent, which must not change a field value. */
  @Test
  void indexXmlDocuments_keepsFieldValuesExactly() throws Exception {
    indexingService.indexXmlDocuments(
        COLLECTION_NAME,
        "<add><doc><field name='id'>xml-exact</field><field name='body_s'>"
            + "a&#13;b\r\nc\t&lt;d&gt; &amp; ]]&gt; <![CDATA[<delete/>]]> \u4e2d \ud83d\ude00"
            + "</field></doc></add>");

    assertEquals(
        "a\rb\nc\t<d> & ]]> <delete/> \u4e2d \ud83d\ude00",
        solrClient
            .query(COLLECTION_NAME, new SolrQuery("id:xml-exact"))
            .getResults()
            .getFirst()
            .getFirstValue("body_s"));
  }

  @Test
  void indexXmlDocuments_forwardsSolrUpdateXmlAndRejectsCommands() throws Exception {
    IndexingResult result =
        indexingService.indexXmlDocuments(
            COLLECTION_NAME,
            """
				<add>
				  <doc>
				    <field name="id">xml-001</field>
				    <field name="title">Gamma</field>
				    <field name="genres">Sci-Fi</field>
				    <field name="genres">Drama</field>
				  </doc>
				</add>
				""");

    assertEquals(
        new IndexingResult(COLLECTION_NAME, IndexingResult.Format.xml, null, null, null, null),
        result);
    var gamma =
        solrClient.query(COLLECTION_NAME, new SolrQuery("id:xml-001")).getResults().getFirst();
    assertEquals("Gamma", gamma.getFirstValue("title"));
    assertEquals(List.of("Sci-Fi", "Drama"), gamma.getFieldValues("genres"));

    assertThrows(
        DocumentProcessingException.class,
        () ->
            indexingService.indexXmlDocuments(
                COLLECTION_NAME, "<delete><id>xml-001</id></delete>"));
    assertThrows(
        DocumentProcessingException.class,
        () ->
            indexingService.indexXmlDocuments(
                COLLECTION_NAME, "<add><delete><id>xml-001</id></delete></add>"));
    assertEquals(
        1,
        solrClient.query(COLLECTION_NAME, new SolrQuery("id:xml-001")).getResults().getNumFound());
  }
}
