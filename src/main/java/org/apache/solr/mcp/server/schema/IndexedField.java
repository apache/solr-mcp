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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.solr.client.solrj.response.LukeResponse;
import org.apache.solr.common.luke.FieldFlag;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.annotation.JsonSerialize;

/**
 * A field that holds data in a collection, as {@code list-fields} and the {@code
 * solr://{collection}/fields} resource report it from Solr's Luke handler.
 *
 * @param name the field name, such as {@code genre_s}
 * @param type the field type name
 * @param flags the schema properties in effect for the field, as SolrJ decodes Luke's flag letters
 * @param docs the number of documents with terms in the field; 0 when Luke does not count them
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record IndexedField(
    String name,
    @Nullable String type,
    @JsonSerialize(contentUsing = FlagNameSerializer.class) Set<FieldFlag> flags,
    long docs) {

  /** Copies the flags, in declaration order, so the record cannot change after it is built. */
  public IndexedField {
    EnumSet<FieldFlag> copy = EnumSet.noneOf(FieldFlag.class);
    copy.addAll(flags);
    flags = Collections.unmodifiableSet(copy);
  }

  /**
   * Builds the listing from SolrJ's parsed Luke fields, ordered by field name.
   *
   * @param fields SolrJ's per-field Luke information, or {@code null} when Luke listed none
   * @return the fields, ordered by name
   */
  static List<IndexedField> fromLuke(@Nullable Map<String, LukeResponse.FieldInfo> fields) {
    if (fields == null) {
      return List.of();
    }
    List<IndexedField> listed = new ArrayList<>(fields.size());
    for (LukeResponse.FieldInfo field : fields.values()) {
      listed.add(fromLuke(field));
    }
    listed.sort(Comparator.comparing(IndexedField::name));
    return List.copyOf(listed);
  }

  /**
   * One field. {@link LukeResponse.FieldInfo#getSchemaFlags()} returns the index flags, which the
   * request turns off, so the schema letters are decoded with SolrJ's own parser.
   */
  private static IndexedField fromLuke(LukeResponse.FieldInfo field) {
    String schema = field.getSchema();
    return new IndexedField(
        field.getName(),
        field.getType(),
        schema == null
            ? EnumSet.noneOf(FieldFlag.class)
            : LukeResponse.FieldInfo.parseFlags(schema),
        field.getDocs());
  }

  /**
   * Writes a {@link FieldFlag} by its constant name, such as {@code DOC_VALUES}, the value the
   * generated output schema lists. Jackson 3 writes enums with {@code toString()} by default, which
   * for {@code FieldFlag} is Luke's legend text, such as {@code "D - DocValues"}.
   */
  public static final class FlagNameSerializer extends ValueSerializer<FieldFlag> {
    @Override
    public void serialize(FieldFlag flag, JsonGenerator generator, SerializationContext context) {
      generator.writeString(flag.name());
    }
  }
}
