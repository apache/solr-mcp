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
package org.apache.solr.mcp.server.schema;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.solr.client.solrj.request.schema.AnalyzerDefinition;
import org.apache.solr.client.solrj.request.schema.FieldTypeDefinition;
import org.apache.solr.client.solrj.response.schema.SchemaRepresentation;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.common.util.Utils;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * A collection's schema, returned by the {@code get-schema} tool and the {@code
 * solr://{collection}/schema} resource.
 *
 * <p>Every record holds only the properties the contract names. An attribute Solr sends that the
 * contract does not name is not passed on, with two exceptions: the scalar settings of a field
 * type, an analyzer or an analyzer component, such as {@code positionIncrementGap} or {@code
 * luceneMatchVersion}, go into its {@code parameters}, because which settings exist depends on the
 * Solr class the user chose; and a field's or field type's {@code metadata}, the key-value
 * descriptions a schema attaches for people and agents (SOLR-18678), is passed on whole, because
 * its keys and values are the schema author's.
 *
 * <p>{@link Field} and {@link FieldType} report each schema property the schema declares as a
 * {@code Boolean}, and leave out the ones it does not, so a declared {@code false} is kept. The
 * same {@link Field} and {@link FieldType} objects are what {@code add-fields} and {@code
 * add-field-types} accept.
 *
 * @param name the schema's name
 * @param version the schema version
 * @param uniqueKey the name of the unique-key field
 * @param fieldTypes the field types
 * @param fields the declared fields
 * @param dynamicFields the dynamic-field patterns
 * @param copyFields the copy-field rules
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CollectionSchema(
    @Nullable String name,
    @Nullable Float version,
    @Nullable String uniqueKey,
    List<FieldType> fieldTypes,
    List<Field> fields,
    List<Field> dynamicFields,
    List<CopyField> copyFields) {

  /** Reads Solr's JSON, dropping the attributes the contract does not name. */
  private static final JsonMapper SOLR_JSON =
      JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

  /** The Schema API's key for a field type's, analyzer's or component's class. */
  private static final String CLASS = "class";

  /** The key for a schema's, field's, field type's or component's name. */
  private static final String NAME_KEY = "name";

  /** The contract's key for a Solr class, which the Schema API spells {@link #CLASS}. */
  private static final String CLASS_NAME = "className";

  /**
   * The contract's key for class-specific settings, which the Schema API sends as top-level keys.
   */
  private static final String PARAMETERS = "parameters";

  /**
   * The key, in the Schema API and the contract alike, for a field's or field type's key-value
   * metadata. It follows SOLR-18678, which has not settled the name yet, so it may change.
   */
  private static final String METADATA = "metadata";

  /** The Schema API's keys for the schema and its three named lists. */
  private static final String SCHEMA = "schema";

  private static final String FIELDS = "fields";

  private static final String DYNAMIC_FIELDS = "dynamicFields";

  private static final String FIELD_TYPES = "fieldTypes";

  /** The keys, in the Schema API and the contract alike, for an analyzer's chain. */
  private static final String CHAR_FILTERS = "charFilters";

  private static final String TOKENIZER = "tokenizer";
  private static final String FILTERS = "filters";

  /** The Schema API's keys for a field type's four analyzer slots. */
  private static final String ANALYZER = "analyzer";

  private static final String INDEX_ANALYZER = "indexAnalyzer";
  private static final String QUERY_ANALYZER = "queryAnalyzer";
  private static final String MULTI_TERM_ANALYZER = "multiTermAnalyzer";

  /** A field type's analyzer slots, as the Schema API and the contract both name them. */
  private static final List<String> ANALYZER_SLOTS =
      List.of(ANALYZER, INDEX_ANALYZER, QUERY_ANALYZER, MULTI_TERM_ANALYZER);

  /**
   * The schema properties the contract names, in the order {@link Field} and {@link FieldType}
   * declare them as {@code Boolean} components. A test checks the two stay in step.
   */
  static final List<String> SCHEMA_PROPERTIES =
      List.of(
          "indexed",
          "stored",
          "docValues",
          "multiValued",
          "required",
          "uninvertible",
          "omitNorms",
          "omitTermFreqAndPositions",
          "omitPositions",
          "termVectors",
          "termPositions",
          "termOffsets",
          "termPayloads",
          "sortMissingFirst",
          "sortMissingLast",
          "useDocValuesAsStored",
          "large");

  /** Copies the lists so the record cannot change after it is built. */
  public CollectionSchema {
    fieldTypes = List.copyOf(fieldTypes);
    fields = List.copyOf(fields);
    dynamicFields = List.copyOf(dynamicFields);
    copyFields = List.copyOf(copyFields);
  }

  /**
   * Builds the schema from SolrJ's parsed Schema API response.
   *
   * @param schema the schema as SolrJ's {@code SchemaResponse} represents it
   * @return the schema
   */
  static CollectionSchema fromSolr(
      SchemaRepresentation schema, @Nullable NamedList<Object> response) {
    Map<String, Object> typeMetadata = metadataByName(response, FIELD_TYPES);
    Map<String, Object> fieldMetadata = metadataByName(response, FIELDS);
    Map<String, Object> dynamicFieldMetadata = metadataByName(response, DYNAMIC_FIELDS);
    return new CollectionSchema(
        schema.getName(),
        schema.getVersion(),
        schema.getUniqueKey(),
        orEmpty(schema.getFieldTypes()).stream()
            .map(definition -> FieldType.fromSolr(definition, typeMetadata))
            .toList(),
        orEmpty(schema.getFields()).stream()
            .map(field -> Field.fromSolr(field, fieldMetadata))
            .toList(),
        orEmpty(schema.getDynamicFields()).stream()
            .map(field -> Field.fromSolr(field, dynamicFieldMetadata))
            .toList(),
        orEmpty(schema.getCopyFields()).stream()
            .map(copyField -> SOLR_JSON.convertValue(copyField, CopyField.class))
            .toList());
  }

  /**
   * A declared field or dynamic-field pattern. A schema property is present only when the schema
   * declares it; an absent one inherits from the field type.
   *
   * @param name the field name, or the pattern for a dynamic field
   * @param type the field type name
   * @param defaultValue the default value, when set
   * @param metadata the schema author's key-value metadata for the field, such as {@code
   *     dc:description}, when the schema declares any
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Field(
      String name,
      String type,
      @JsonProperty("default") @Nullable String defaultValue,
      @Nullable Boolean indexed,
      @Nullable Boolean stored,
      @Nullable Boolean docValues,
      @Nullable Boolean multiValued,
      @Nullable Boolean required,
      @Nullable Boolean uninvertible,
      @Nullable Boolean omitNorms,
      @Nullable Boolean omitTermFreqAndPositions,
      @Nullable Boolean omitPositions,
      @Nullable Boolean termVectors,
      @Nullable Boolean termPositions,
      @Nullable Boolean termOffsets,
      @Nullable Boolean termPayloads,
      @Nullable Boolean sortMissingFirst,
      @Nullable Boolean sortMissingLast,
      @Nullable Boolean useDocValuesAsStored,
      @Nullable Boolean large,
      @Nullable Map<String, Object> metadata) {

    /**
     * Copies the metadata so the record cannot change after it is built. Empty metadata means none.
     */
    public Field {
      metadata = copyMetadata(metadata);
    }

    static Field fromSolr(Map<String, Object> field, Map<String, Object> metadataByName) {
      Map<String, Object> contract = new LinkedHashMap<>(field);
      contract.put(
          METADATA, metadataFromSolr(metadataByName.get(String.valueOf(field.get(NAME_KEY)))));
      return SOLR_JSON.convertValue(contract, Field.class);
    }

    /** The field as Schema API {@code add-field} attributes. */
    Map<String, Object> toSolr() {
      return SOLR_JSON.convertValue(this, ATTRIBUTES);
    }
  }

  /**
   * A field type.
   *
   * @param name the field type name
   * @param className the Solr class implementing it, such as {@code solr.TextField}
   * @param analyzer the analyzer used for both indexing and querying, when one is declared
   * @param indexAnalyzer the analyzer used when indexing, when declared separately
   * @param queryAnalyzer the analyzer used when querying, when declared separately
   * @param multiTermAnalyzer the analyzer used for multi-term queries, when declared
   * @param parameters the class-specific settings, such as {@code positionIncrementGap}
   * @param metadata the schema author's key-value metadata for the field type, when the schema
   *     declares any
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record FieldType(
      String name,
      String className,
      @Nullable Boolean indexed,
      @Nullable Boolean stored,
      @Nullable Boolean docValues,
      @Nullable Boolean multiValued,
      @Nullable Boolean required,
      @Nullable Boolean uninvertible,
      @Nullable Boolean omitNorms,
      @Nullable Boolean omitTermFreqAndPositions,
      @Nullable Boolean omitPositions,
      @Nullable Boolean termVectors,
      @Nullable Boolean termPositions,
      @Nullable Boolean termOffsets,
      @Nullable Boolean termPayloads,
      @Nullable Boolean sortMissingFirst,
      @Nullable Boolean sortMissingLast,
      @Nullable Boolean useDocValuesAsStored,
      @Nullable Boolean large,
      @Nullable Analyzer analyzer,
      @Nullable Analyzer indexAnalyzer,
      @Nullable Analyzer queryAnalyzer,
      @Nullable Analyzer multiTermAnalyzer,
      @Nullable Map<String, String> parameters,
      @Nullable Map<String, Object> metadata) {

    /** The attributes that are not class-specific {@code parameters}. */
    private static final Set<String> NAMED = named();

    private static Set<String> named() {
      Set<String> named = new HashSet<>(SCHEMA_PROPERTIES);
      named.addAll(ANALYZER_SLOTS);
      named.add(NAME_KEY);
      named.add(CLASS);
      named.add(METADATA);
      return Set.copyOf(named);
    }

    /**
     * Copies the parameters, ordered by name, and the metadata, so the record cannot change after
     * it is built. A client may leave either out; that means none.
     */
    public FieldType {
      parameters = sorted(parameters);
      metadata = copyMetadata(metadata);
    }

    static FieldType fromSolr(FieldTypeDefinition definition, Map<String, Object> metadataByName) {
      // Collect what the contract names under the contract's keys, then let Jackson build the
      // record, as for Field: the Schema API's "class" becomes className, the analyzers and
      // parameters are mapped first because their own attributes are collected, not dropped.
      Map<String, Object> type = orEmpty(definition.getAttributes());
      Map<String, Object> contract = new LinkedHashMap<>();
      contract.put(NAME_KEY, type.get(NAME_KEY));
      contract.put(CLASS_NAME, type.get(CLASS));
      for (String property : SCHEMA_PROPERTIES) {
        if (type.get(property) instanceof Boolean value) {
          contract.put(property, value);
        }
      }
      putAnalyzer(contract, ANALYZER, definition.getAnalyzer());
      putAnalyzer(contract, INDEX_ANALYZER, definition.getIndexAnalyzer());
      putAnalyzer(contract, QUERY_ANALYZER, definition.getQueryAnalyzer());
      putAnalyzer(contract, MULTI_TERM_ANALYZER, definition.getMultiTermAnalyzer());
      contract.put(PARAMETERS, scalarParameters(type, NAMED));
      contract.put(
          METADATA, metadataFromSolr(metadataByName.get(String.valueOf(type.get(NAME_KEY)))));
      return SOLR_JSON.convertValue(contract, FieldType.class);
    }

    private static void putAnalyzer(
        Map<String, Object> contract, String slot, @Nullable AnalyzerDefinition definition) {
      if (definition != null) {
        contract.put(slot, Analyzer.fromSolr(definition));
      }
    }

    /** The field type's own attributes, without its analyzers, as the Schema API names them. */
    Map<String, Object> attributesToSolr() {
      Map<String, Object> attributes = new LinkedHashMap<>(sorted(parameters));
      Map<String, Object> declared = SOLR_JSON.convertValue(this, ATTRIBUTES);
      // The analyzers go to SolrJ's typed AnalyzerDefinition slots; className and parameters are
      // this record's names for what the Schema API spells as "class" and as top-level keys.
      declared.keySet().removeAll(Set.of(CLASS_NAME, PARAMETERS));
      declared.keySet().removeAll(ANALYZER_SLOTS);
      attributes.putAll(declared);
      attributes.put(CLASS, className);
      return attributes;
    }
  }

  /**
   * An analyzer: an optional char-filter chain, a tokenizer and a filter chain, or a single Lucene
   * analyzer class.
   *
   * @param className the analyzer class, when the analyzer is one class rather than a chain
   * @param charFilters the char filters, in order
   * @param tokenizer the tokenizer, when the analyzer is a chain
   * @param filters the token filters, in order
   * @param parameters other analyzer settings, such as {@code luceneMatchVersion}
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Analyzer(
      @Nullable String className,
      @Nullable List<AnalyzerComponent> charFilters,
      @Nullable AnalyzerComponent tokenizer,
      @Nullable List<AnalyzerComponent> filters,
      @Nullable Map<String, String> parameters) {

    private static final Set<String> NAMED = Set.of(CLASS, CHAR_FILTERS, TOKENIZER, FILTERS);

    /**
     * Copies the collections so the record cannot change after it is built. A client may leave any
     * of them out; that means none.
     */
    public Analyzer {
      charFilters = charFilters == null ? List.of() : List.copyOf(charFilters);
      filters = filters == null ? List.of() : List.copyOf(filters);
      parameters = sorted(parameters);
    }

    static Analyzer fromSolr(AnalyzerDefinition definition) {
      Map<String, Object> attributes = orEmpty(definition.getAttributes());
      Map<String, Object> tokenizer = definition.getTokenizer();
      return new Analyzer(
          string(attributes, CLASS),
          orEmpty(definition.getCharFilters()).stream().map(AnalyzerComponent::fromSolr).toList(),
          tokenizer == null ? null : AnalyzerComponent.fromSolr(tokenizer),
          orEmpty(definition.getFilters()).stream().map(AnalyzerComponent::fromSolr).toList(),
          scalarParameters(attributes, NAMED));
    }

    /** This analyzer's own attributes, as the Schema API names them. */
    Map<String, Object> attributesToSolr() {
      Map<String, Object> attributes = new LinkedHashMap<>(sorted(parameters));
      if (className != null) {
        attributes.put(CLASS, className);
      }
      return attributes;
    }

    /** The char filters; empty when there are none. */
    List<AnalyzerComponent> charFilterList() {
      return charFilters == null ? List.of() : charFilters;
    }

    /** The token filters; empty when there are none. */
    List<AnalyzerComponent> filterList() {
      return filters == null ? List.of() : filters;
    }
  }

  /**
   * A tokenizer, char filter or token filter, named by Solr's short name or by its class.
   *
   * @param name the short name, such as {@code standard} or {@code lowercase}
   * @param className the factory class, such as {@code solr.StandardTokenizerFactory}
   * @param parameters the component's settings, such as {@code ignoreCase}
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record AnalyzerComponent(
      @Nullable String name, @Nullable String className, @Nullable Map<String, String> parameters) {

    private static final Set<String> NAMED = Set.of(NAME_KEY, CLASS);

    /**
     * Copies the parameters, ordered by name, so the record cannot change after it is built. A
     * client may leave them out; that means none.
     */
    public AnalyzerComponent {
      parameters = sorted(parameters);
    }

    static AnalyzerComponent fromSolr(Map<String, Object> component) {
      return new AnalyzerComponent(
          string(component, NAME_KEY),
          string(component, CLASS),
          scalarParameters(component, NAMED));
    }

    /** The component as the Schema API names its attributes. */
    Map<String, Object> toSolr() {
      Map<String, Object> attributes = new LinkedHashMap<>();
      if (name != null) {
        attributes.put(NAME_KEY, name);
      }
      if (className != null) {
        attributes.put(CLASS, className);
      }
      attributes.putAll(sorted(parameters));
      return attributes;
    }
  }

  /**
   * A copy-field rule.
   *
   * @param source the source field or pattern
   * @param dest the destination field
   * @param maxChars the most characters copied, when limited
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record CopyField(String source, String dest, @Nullable Integer maxChars) {}

  private static final TypeReference<Map<String, Object>> ATTRIBUTES = new TypeReference<>() {};

  private static @Nullable String string(Map<String, Object> map, String key) {
    return map.get(key) instanceof String value ? value : null;
  }

  /**
   * The scalar attributes of {@code map} not in {@code named}, as strings. Nested values, such as a
   * similarity definition, are not part of the contract and are left out.
   */
  private static Map<String, String> scalarParameters(Map<String, Object> map, Set<String> named) {
    Map<String, String> parameters = new TreeMap<>();
    map.forEach(
        (key, value) -> {
          if (!named.contains(key)
              && (value instanceof String || value instanceof Number || value instanceof Boolean)) {
            parameters.put(key, String.valueOf(value));
          }
        });
    return parameters;
  }

  /**
   * Each entry's raw {@code metadata}, by name, from one of the schema's lists ({@code fields},
   * {@code dynamicFields} or {@code fieldTypes}) in the response SolrJ keeps. SolrJ's {@code
   * SchemaResponse} drops every attribute whose value is a {@code NamedList} or a {@code List}, and
   * SOLR-18678's metadata is one of those, so it never reaches {@link SchemaRepresentation}. This
   * is the only key read from the raw response; everything else comes from SolrJ's parsing.
   */
  private static Map<String, Object> metadataByName(
      @Nullable NamedList<Object> response, String list) {
    Map<String, Object> byName = new LinkedHashMap<>();
    if (response != null
        && Utils.getObjectByPath(response, false, List.of(SCHEMA, list))
            instanceof List<?> entries) {
      for (Object entry : entries) {
        if (entry instanceof NamedList<?> attributes && attributes.get(METADATA) != null) {
          byName.put(String.valueOf(attributes.get(NAME_KEY)), attributes.get(METADATA));
        }
      }
    }
    return byName;
  }

  /**
   * Solr's metadata for a field or field type, as a map in the schema's order, or {@code null} when
   * there is none. SOLR-18678 may send it as a JSON object, or as a NamedList's flat {@code [key,
   * value, key, value]} array; both become a map. A key the array repeats keeps every value, as a
   * list. Values are passed on as Solr sends them, nested ones included.
   */
  private static @Nullable Map<String, Object> metadataFromSolr(@Nullable Object metadata) {
    Map<String, Object> map = new LinkedHashMap<>();
    if (metadata instanceof Map<?, ?> object) {
      object.forEach((key, value) -> map.put(String.valueOf(key), value));
    } else if (metadata instanceof List<?> pairs && isFlatNamedList(pairs)) {
      Map<String, List<@Nullable Object>> values = new LinkedHashMap<>();
      for (int i = 0; i < pairs.size(); i += 2) {
        values
            .computeIfAbsent((String) pairs.get(i), key -> new ArrayList<>())
            .add(pairs.get(i + 1));
      }
      values.forEach((key, all) -> map.put(key, all.size() == 1 ? all.getFirst() : all));
    }
    return copyMetadata(map);
  }

  /** Whether {@code list} is a NamedList rendered flat: an even run of string keys and values. */
  private static boolean isFlatNamedList(List<?> list) {
    if (list.size() % 2 != 0) {
      return false;
    }
    for (int i = 0; i < list.size(); i += 2) {
      if (!(list.get(i) instanceof String)) {
        return false;
      }
    }
    return true;
  }

  private static @Nullable Map<String, Object> copyMetadata(
      @Nullable Map<String, Object> metadata) {
    return metadata == null || metadata.isEmpty()
        ? null
        : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
  }

  private static Map<String, String> sorted(@Nullable Map<String, String> parameters) {
    return parameters == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(parameters));
  }

  private static <T> List<T> orEmpty(@Nullable List<T> list) {
    return list == null ? List.of() : list;
  }

  private static Map<String, Object> orEmpty(@Nullable Map<String, Object> map) {
    return map == null ? Map.of() : map;
  }
}
