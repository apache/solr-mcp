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
package org.apache.solr.mcp.server;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.solr.mcp.server.alias.AliasService;
import org.apache.solr.mcp.server.cluster.ClusterService;
import org.apache.solr.mcp.server.collection.CollectionService;
import org.apache.solr.mcp.server.indexing.IndexingService;
import org.apache.solr.mcp.server.indexing.UrlIndexingService;
import org.apache.solr.mcp.server.schema.SchemaService;
import org.apache.solr.mcp.server.search.SearchService;
import org.apache.solr.mcp.server.security.McpAuthorities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.springframework.ai.mcp.annotation.McpComplete;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Tests for MCP tool registration and annotation validation. Ensures all services expose their
 * methods correctly as MCP tools with proper annotations and descriptions.
 */
class McpToolRegistrationTest {

  @Test
  void testSearchServiceHasToolAnnotation() throws NoSuchMethodException {
    // Get the search method from SearchService
    Method searchMethod =
        SearchService.class.getMethod(
            "search",
            String.class,
            String.class,
            List.class,
            List.class,
            List.class,
            Integer.class,
            Integer.class,
            List.class,
            List.class);

    // Verify it has the @McpTool annotation
    assertTrue(
        searchMethod.isAnnotationPresent(McpTool.class),
        "SearchService.search method should have @McpTool annotation");

    // Verify the annotation properties
    McpTool toolAnnotation = searchMethod.getAnnotation(McpTool.class);
    assertEquals("search", toolAnnotation.name(), "McpTool name should be 'search' (kebab-case)");
    assertNotNull(toolAnnotation.description(), "McpTool description should not be null");
    assertFalse(toolAnnotation.description().isBlank(), "McpTool description should not be blank");
  }

  @Test
  void testSearchServiceToolParametersHaveAnnotations() throws NoSuchMethodException {
    // Get the search method
    Method searchMethod =
        SearchService.class.getMethod(
            "search",
            String.class,
            String.class,
            List.class,
            List.class,
            List.class,
            Integer.class,
            Integer.class,
            List.class,
            List.class);

    // Verify all parameters have @McpToolParam annotations
    Parameter[] parameters = searchMethod.getParameters();
    assertTrue(parameters.length > 0, "Search method should have parameters");

    for (Parameter param : parameters) {
      assertTrue(
          param.isAnnotationPresent(McpToolParam.class),
          "Parameter " + param.getName() + " should have @McpToolParam annotation");

      McpToolParam paramAnnotation = param.getAnnotation(McpToolParam.class);
      assertNotNull(
          paramAnnotation.description(),
          "Parameter " + param.getName() + " should have description");
      assertFalse(
          paramAnnotation.description().isBlank(),
          "Parameter " + param.getName() + " description should not be blank");
    }
  }

  @Test
  void testIndexingServiceHasToolAnnotations() {
    // Get all methods from IndexingService
    Method[] methods = IndexingService.class.getDeclaredMethods();

    // Find methods with @McpTool annotation
    List<Method> mcpToolMethods =
        Arrays.stream(methods).filter(method -> method.isAnnotationPresent(McpTool.class)).toList();

    // Verify at least one method has the annotation
    assertFalse(
        mcpToolMethods.isEmpty(),
        "IndexingService should have at least one method with @McpTool annotation");

    // Verify each tool has proper annotations
    for (Method method : mcpToolMethods) {
      McpTool toolAnnotation = method.getAnnotation(McpTool.class);
      assertNotNull(toolAnnotation.name(), "Tool name should not be null");
      assertFalse(toolAnnotation.name().isBlank(), "Tool name should not be blank");
      assertNotNull(toolAnnotation.description(), "Tool description should not be null");
      assertFalse(toolAnnotation.description().isBlank(), "Tool description should not be blank");
    }
  }

  @Test
  void testCollectionServiceHasToolAnnotations() {
    // Get all methods from CollectionService
    Method[] methods = CollectionService.class.getDeclaredMethods();

    // Find methods with @McpTool annotation
    List<Method> mcpToolMethods =
        Arrays.stream(methods).filter(method -> method.isAnnotationPresent(McpTool.class)).toList();

    // Verify at least one method has the annotation
    assertFalse(
        mcpToolMethods.isEmpty(),
        "CollectionService should have at least one method with @McpTool annotation");

    // Verify each tool has proper annotations
    for (Method method : mcpToolMethods) {
      McpTool toolAnnotation = method.getAnnotation(McpTool.class);
      assertNotNull(toolAnnotation.description(), "Tool description should not be null");
      assertFalse(toolAnnotation.description().isBlank(), "Tool description should not be blank");
    }
  }

  @Test
  void testSchemaServiceHasToolAnnotations() {
    // Get all methods from SchemaService
    Method[] methods = SchemaService.class.getDeclaredMethods();

    // Find methods with @McpTool annotation
    List<Method> mcpToolMethods =
        Arrays.stream(methods).filter(method -> method.isAnnotationPresent(McpTool.class)).toList();

    // Verify at least one method has the annotation
    assertFalse(
        mcpToolMethods.isEmpty(),
        "SchemaService should have at least one method with @McpTool annotation");

    // Verify each tool has proper annotations
    for (Method method : mcpToolMethods) {
      McpTool toolAnnotation = method.getAnnotation(McpTool.class);
      assertNotNull(toolAnnotation.description(), "Tool description should not be null");
      assertFalse(toolAnnotation.description().isBlank(), "Tool description should not be blank");
    }
  }

  @Test
  void testAllMcpToolsHaveUniqueNames() {
    // Collect all MCP tool names from all services
    List<String> toolNames = new java.util.ArrayList<>();

    // SearchService
    addToolNames(SearchService.class, toolNames);

    // IndexingService
    addToolNames(IndexingService.class, toolNames);
    addToolNames(UrlIndexingService.class, toolNames);

    // CollectionService
    addToolNames(CollectionService.class, toolNames);

    // SchemaService
    addToolNames(SchemaService.class, toolNames);

    // ClusterService
    addToolNames(ClusterService.class, toolNames);

    // Verify all tool names are unique
    long uniqueCount = toolNames.stream().distinct().count();
    assertEquals(
        toolNames.size(),
        uniqueCount,
        "All MCP tool names should be unique across all services. Found tools: " + toolNames);
  }

  @Test
  void testMcpToolParametersFollowConventions() throws NoSuchMethodException {
    // Get the search method
    Method searchMethod =
        SearchService.class.getMethod(
            "search",
            String.class,
            String.class,
            List.class,
            List.class,
            List.class,
            Integer.class,
            Integer.class,
            List.class,
            List.class);

    Parameter[] parameters = searchMethod.getParameters();

    // Verify first parameter (collection) is required
    McpToolParam firstParam = parameters[0].getAnnotation(McpToolParam.class);
    assertTrue(firstParam.required(), "The collection parameter should be required");

    // Verify optional parameters have required=false
    for (int i = 1; i < parameters.length; i++) {
      McpToolParam param = parameters[i].getAnnotation(McpToolParam.class);
      assertFalse(param.required(), parameters[i].getName() + " should be optional");
      assertNotNull(
          param.description(), "Parameter should have description indicating if it's optional");
    }
  }

  @Test
  void testCollectionCompletionsCoverSchemaResourceAndCollectionTakingPrompts() {
    // Each (ref/prompt name, ref/resource uri) pair is a separate completion
    // binding in the MCP protocol, so every prompt that takes a `collection`
    // argument needs its own @McpComplete handler. The resource-template handler
    // alone does NOT cover prompt arguments — Spring AI registers them in
    // disjoint maps keyed by reference type.
    List<McpComplete> completions =
        Arrays.stream(CollectionService.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(McpComplete.class))
            .map(method -> method.getAnnotation(McpComplete.class))
            .toList();

    // One resource-template binding per collection-scoped resource.
    List<String> uriBindings =
        completions.stream().map(McpComplete::uri).filter(uri -> !uri.isEmpty()).sorted().toList();
    assertEquals(
        List.of("solr://{collection}/fields", "solr://{collection}/schema"),
        uriBindings,
        "One resource-template completion expected per collection-scoped resource");

    // One prompt binding per prompt that takes a `collection` argument.
    // Referenced via the owning services' constants so a rename or deletion breaks compilation
    // here, not silently at runtime.
    List<String> promptBindings =
        completions.stream()
            .map(McpComplete::prompt)
            .filter(prompt -> !prompt.isEmpty())
            .sorted()
            .toList();
    assertEquals(
        Stream.of(
                SchemaService.DESIGN_SCHEMA_PROMPT,
                IndexingService.INDEX_DATA_PROMPT,
                SearchService.SEARCH_COLLECTION_PROMPT,
                SchemaService.VIEW_SCHEMA_PROMPT)
            .sorted()
            .toList(),
        promptBindings,
        "Every prompt with a `collection` arg needs its own @McpComplete(prompt=...) binding");

    // `uri` and `prompt` are mutually exclusive per the @McpComplete contract.
    for (McpComplete c : completions) {
      assertTrue(
          c.uri().isEmpty() ^ c.prompt().isEmpty(),
          "@McpComplete must set exactly one of uri/prompt, not both or neither");
    }
  }

  /** The annotations that make a method an MCP entry point. */
  private static final List<Class<? extends Annotation>> MCP_ANNOTATIONS =
      List.of(McpTool.class, McpResource.class, McpPrompt.class, McpComplete.class);

  /**
   * The classes whose MCP entry points {@link #everyMcpEndpointRequiresItsScope} checks. {@link
   * #everyClassWithAnMcpEndpointIsScopeChecked} keeps the list complete.
   */
  private static final List<Class<?>> MCP_ENDPOINT_CLASSES =
      List.of(
          CollectionService.class,
          SchemaService.class,
          SearchService.class,
          IndexingService.class,
          UrlIndexingService.class,
          AliasService.class,
          ClusterService.class);

  /**
   * Every class in the server with an MCP entry point is in {@link #MCP_ENDPOINT_CLASSES}, so an
   * endpoint in a new class cannot escape the scope check. Classpath scanning reads class files,
   * which a native image does not carry, so this runs on the JVM only; the scope check itself runs
   * in both.
   */
  @Test
  @DisabledInNativeImage
  void everyClassWithAnMcpEndpointIsScopeChecked() {
    ClassPathScanningCandidateComponentProvider scanner =
        new ClassPathScanningCandidateComponentProvider(false);
    scanner.addIncludeFilter(
        (metadataReader, metadataReaderFactory) ->
            MCP_ANNOTATIONS.stream()
                .anyMatch(
                    annotation ->
                        metadataReader
                            .getAnnotationMetadata()
                            .hasAnnotatedMethods(annotation.getName())));

    Set<String> scanned =
        scanner.findCandidateComponents(Main.class.getPackageName()).stream()
            .map(definition -> Objects.requireNonNull(definition.getBeanClassName()))
            .collect(Collectors.toCollection(TreeSet::new));
    Set<String> checked =
        MCP_ENDPOINT_CLASSES.stream()
            .map(Class::getName)
            .collect(Collectors.toCollection(TreeSet::new));

    assertEquals(
        checked,
        scanned,
        "Every class with an @McpTool, @McpResource, @McpPrompt or @McpComplete method must be in"
            + " MCP_ENDPOINT_CLASSES, so its endpoints get a scope check");
  }

  private static final Map<String, String> EXPECTED_ENDPOINT_SCOPES =
      Map.ofEntries(
          // SearchService
          Map.entry("SearchService#search", McpAuthorities.READ),
          Map.entry("SearchService#searchCollectionPrompt", McpAuthorities.READ),

          // CollectionService
          Map.entry("CollectionService#getCollectionsResource", McpAuthorities.READ),
          Map.entry("CollectionService#completeCollection", McpAuthorities.READ),
          Map.entry("CollectionService#completeSearchCollectionPromptArg", McpAuthorities.READ),
          Map.entry("CollectionService#completeIndexDataPromptArg", McpAuthorities.READ),
          Map.entry("CollectionService#completeViewSchemaPromptArg", McpAuthorities.READ),
          Map.entry("CollectionService#completeDesignSchemaPromptArg", McpAuthorities.READ),
          Map.entry("CollectionService#listCollections", McpAuthorities.READ),
          Map.entry("CollectionService#getCollectionStats", McpAuthorities.READ),
          Map.entry("CollectionService#checkHealth", McpAuthorities.READ),
          Map.entry("CollectionService#createCollection", McpAuthorities.ADMIN),
          Map.entry("CollectionService#exploreCollectionsPrompt", McpAuthorities.READ),
          Map.entry("CollectionService#setupCollectionPrompt", McpAuthorities.READ),
          Map.entry("CollectionService#completeFieldsResourceCollection", McpAuthorities.READ),

          // IndexingService
          Map.entry("IndexingService#indexJsonDocuments", McpAuthorities.WRITE),
          Map.entry("IndexingService#indexCsvDocuments", McpAuthorities.WRITE),
          Map.entry("IndexingService#indexXmlDocuments", McpAuthorities.WRITE),
          Map.entry("IndexingService#indexMarkdownDocuments", McpAuthorities.WRITE),
          Map.entry("IndexingService#indexDataPrompt", McpAuthorities.READ),

          // UrlIndexingService
          Map.entry("UrlIndexingService#indexUrl", McpAuthorities.WRITE),

          // SchemaService
          Map.entry("SchemaService#getSchemaResource", McpAuthorities.READ),
          Map.entry("SchemaService#getSchema", McpAuthorities.READ),
          Map.entry("SchemaService#addFields", McpAuthorities.ADMIN),
          Map.entry("SchemaService#addFieldTypes", McpAuthorities.ADMIN),
          Map.entry("SchemaService#viewSchemaPrompt", McpAuthorities.READ),
          Map.entry("SchemaService#designSchemaPrompt", McpAuthorities.READ),
          Map.entry("SchemaService#listFields", McpAuthorities.READ),
          Map.entry("SchemaService#getFieldsResource", McpAuthorities.READ),

          // AliasService
          Map.entry("AliasService#listAliases", McpAuthorities.READ),
          Map.entry("AliasService#createAlias", McpAuthorities.ADMIN),
          Map.entry("AliasService#deleteAlias", McpAuthorities.ADMIN),

          // ClusterService
          Map.entry("ClusterService#getClusterStatus", McpAuthorities.READ),
          Map.entry("ClusterService#listConfigSets", McpAuthorities.READ),
          Map.entry("ClusterService#getClusterStatusResource", McpAuthorities.READ));

  /**
   * Invariant: every public MCP entry point — tool, resource, prompt, or completion — must carry
   * {@code @PreAuthorize} with its exact required scope constant from {@link McpAuthorities}.
   * Annotating a shared helper is not sufficient because Spring's proxy-based method security is
   * bypassed by self-invocation, so each MCP-visible method must be gated independently.
   *
   * <p>This test asserts that:
   *
   * <ol>
   *   <li>The set of discovered {@code @Mcp*} methods across all service classes exactly equals the
   *       expected map's keys (no unclassified endpoints).
   *   <li>Every method's {@code @PreAuthorize} value matches the expected authority constant.
   * </ol>
   */
  @Test
  void everyMcpEndpointRequiresItsScope() {
    List<Method> discoveredMethods =
        MCP_ENDPOINT_CLASSES.stream()
            .flatMap(serviceClass -> Arrays.stream(serviceClass.getDeclaredMethods()))
            .filter(method -> MCP_ANNOTATIONS.stream().anyMatch(method::isAnnotationPresent))
            .toList();

    Set<String> discoveredKeys =
        discoveredMethods.stream()
            .map(method -> method.getDeclaringClass().getSimpleName() + "#" + method.getName())
            .collect(Collectors.toSet());

    assertEquals(
        EXPECTED_ENDPOINT_SCOPES.keySet(),
        discoveredKeys,
        "Discovered MCP endpoints must exactly match the expected endpoint set");

    for (Method method : discoveredMethods) {
      String key = method.getDeclaringClass().getSimpleName() + "#" + method.getName();
      PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
      assertNotNull(preAuthorize, "Method " + key + " is missing @PreAuthorize annotation");
      assertEquals(
          EXPECTED_ENDPOINT_SCOPES.get(key),
          preAuthorize.value(),
          "Method " + key + " has incorrect @PreAuthorize scope expression");
    }
  }

  // Helper method to extract tool names from a service class
  @Test
  void fieldToolDescriptionsRouteToEachOther() {
    // Several tools talk about fields. A model picks between them by description,
    // so each one names the tool for the job it does not do.
    String listFields = toolDescription(SchemaService.class, "list-fields");
    String getSchema = toolDescription(SchemaService.class, "get-schema");

    assertTrue(listFields.contains("get-schema"), listFields);
    assertTrue(getSchema.contains("list-fields"), getSchema);
    assertTrue(toolDescription(SearchService.class, "search").contains("list-fields"));
    assertTrue(
        toolDescription(CollectionService.class, "get-collection-stats").contains("list-fields"));
  }

  private static String toolDescription(Class<?> serviceClass, String toolName) {
    return Arrays.stream(serviceClass.getDeclaredMethods())
        .map(method -> method.getAnnotation(McpTool.class))
        .filter(tool -> tool != null && tool.name().equals(toolName))
        .map(McpTool::description)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no @McpTool named " + toolName));
  }

  private void addToolNames(Class<?> serviceClass, List<String> toolNames) {
    Method[] methods = serviceClass.getDeclaredMethods();
    Arrays.stream(methods)
        .filter(method -> method.isAnnotationPresent(McpTool.class))
        .forEach(
            method -> {
              McpTool annotation = method.getAnnotation(McpTool.class);
              // Use name if provided, otherwise use method name
              String toolName = annotation.name().isBlank() ? method.getName() : annotation.name();
              toolNames.add(toolName);
            });
  }
}
