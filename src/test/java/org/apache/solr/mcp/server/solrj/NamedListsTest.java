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
package org.apache.solr.mcp.server.solrj;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.math.BigInteger;
import org.apache.solr.common.util.NamedList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for the {@link NamedLists} utility class. Tests all public methods and edge cases for
 * type-safe value extraction from Solr NamedList objects.
 */
class NamedListsTest {

  @Test
  void testGetLong_withNullValue() {
    NamedList<@Nullable Object> namedList = new NamedList<>();
    namedList.add("nullKey", null);

    assertNull(NamedLists.getLong(namedList, "nullKey"));
  }

  @Test
  void testGetLong_withMissingKey() {
    NamedList<Object> namedList = new NamedList<>();

    assertNull(NamedLists.getLong(namedList, "missingKey"));
  }

  @Test
  void testGetLong_withIntegerValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("intKey", 123);

    assertEquals(123L, NamedLists.getLong(namedList, "intKey"));
  }

  @Test
  void testGetLong_withLongValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("longKey", 123456789L);

    assertEquals(123456789L, NamedLists.getLong(namedList, "longKey"));
  }

  @Test
  void testGetLong_withDoubleValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("doubleKey", 123.45);

    assertEquals(123L, NamedLists.getLong(namedList, "doubleKey"));
  }

  @Test
  void testGetLong_withFloatValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("floatKey", 123.45f);

    assertEquals(123L, NamedLists.getLong(namedList, "floatKey"));
  }

  @Test
  void testGetLong_withBigIntegerValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("bigIntKey", new BigInteger("123456789"));

    assertEquals(123456789L, NamedLists.getLong(namedList, "bigIntKey"));
  }

  @Test
  void testGetLong_withBigDecimalValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("bigDecKey", new BigDecimal("123.45"));

    assertEquals(123L, NamedLists.getLong(namedList, "bigDecKey"));
  }

  @Test
  void testGetLong_withValidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("stringKey", "123456");

    assertEquals(123456L, NamedLists.getLong(namedList, "stringKey"));
  }

  @Test
  void testGetLong_withInvalidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("invalidStringKey", "not_a_number");

    assertNull(NamedLists.getLong(namedList, "invalidStringKey"));
  }

  @Test
  void testGetLong_withEmptyStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("emptyStringKey", "");

    assertNull(NamedLists.getLong(namedList, "emptyStringKey"));
  }

  @Test
  void testGetFloat_withNullValue() {
    NamedList<@Nullable Object> namedList = new NamedList<>();
    namedList.add("nullKey", null);

    assertNull(NamedLists.getFloat(namedList, "nullKey"));
  }

  @Test
  void testGetFloat_withMissingKey() {
    NamedList<Object> namedList = new NamedList<>();

    assertNull(NamedLists.getFloat(namedList, "missingKey"));
  }

  @Test
  void testGetFloat_withIntegerValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("intKey", 123);

    assertEquals(123.0f, NamedLists.getFloat(namedList, "intKey"));
  }

  @Test
  void testGetFloat_withFloatValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("floatKey", 123.45f);

    assertThat(NamedLists.getFloat(namedList, "floatKey")).isCloseTo(123.45f, within(0.001f));
  }

  @Test
  void testGetFloat_withDoubleValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("doubleKey", 123.456789);

    assertThat(NamedLists.getFloat(namedList, "doubleKey"))
        .isCloseTo(123.456789f, within(0.001f));
  }

  @Test
  void testGetFloat_withLongValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("longKey", 123456789L);

    assertEquals(123456789.0f, NamedLists.getFloat(namedList, "longKey"));
  }

  @Test
  void testGetFloat_withBigDecimalValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("bigDecKey", new BigDecimal("123.45"));

    assertThat(NamedLists.getFloat(namedList, "bigDecKey")).isCloseTo(123.45f, within(0.001f));
  }

  @Test
  void testGetFloat_withValidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("stringKey", "123.45");

    assertThat(NamedLists.getFloat(namedList, "stringKey")).isCloseTo(123.45f, within(0.001f));
  }

  @Test
  void testGetFloat_withInvalidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("invalidStringKey", "not_a_number");

    assertNull(NamedLists.getFloat(namedList, "invalidStringKey"));
  }

  @Test
  void testGetFloat_withEmptyStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("emptyStringKey", "");

    assertNull(NamedLists.getFloat(namedList, "emptyStringKey"));
  }

  @Test
  void testGetInteger_withNullValue() {
    NamedList<@Nullable Object> namedList = new NamedList<>();
    namedList.add("nullKey", null);

    assertNull(NamedLists.getInteger(namedList, "nullKey"));
  }

  @Test
  void testGetInteger_withMissingKey() {
    NamedList<Object> namedList = new NamedList<>();

    assertNull(NamedLists.getInteger(namedList, "missingKey"));
  }

  @Test
  void testGetInteger_withIntegerValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("intKey", 123);

    assertEquals(123, NamedLists.getInteger(namedList, "intKey"));
  }

  @Test
  void testGetInteger_withLongValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("longKey", 123456L);

    assertEquals(123456, NamedLists.getInteger(namedList, "longKey"));
  }

  @Test
  void testGetInteger_withDoubleValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("doubleKey", 123.45);

    assertEquals(123, NamedLists.getInteger(namedList, "doubleKey"));
  }

  @Test
  void testGetInteger_withFloatValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("floatKey", 123.45f);

    assertEquals(123, NamedLists.getInteger(namedList, "floatKey"));
  }

  @Test
  void testGetInteger_withBigIntegerValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("bigIntKey", new BigInteger("123456"));

    assertEquals(123456, NamedLists.getInteger(namedList, "bigIntKey"));
  }

  @Test
  void testGetInteger_withValidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("stringKey", "123456");

    assertEquals(123456, NamedLists.getInteger(namedList, "stringKey"));
  }

  @Test
  void testGetInteger_withInvalidStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("invalidStringKey", "not_a_number");

    assertNull(NamedLists.getInteger(namedList, "invalidStringKey"));
  }

  @Test
  void testGetInteger_withEmptyStringValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("emptyStringKey", "");

    assertNull(NamedLists.getInteger(namedList, "emptyStringKey"));
  }

  @Test
  void testGetInteger_withOverflowValue() {
    NamedList<Object> namedList = new NamedList<>();
    // Value larger than Integer.MAX_VALUE
    namedList.add("overflowKey", Long.MAX_VALUE);

    // Should truncate to int value (overflow behavior)
    assertEquals(-1, NamedLists.getInteger(namedList, "overflowKey"));
  }

  @Test
  void testGetLong_withNegativeValues() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("negativeKey", -123456);

    assertEquals(-123456L, NamedLists.getLong(namedList, "negativeKey"));
  }

  @Test
  void testGetFloat_withNegativeValues() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("negativeKey", -123.45f);

    assertThat(NamedLists.getFloat(namedList, "negativeKey"))
        .isCloseTo(-123.45f, within(0.001f));
  }

  @Test
  void testGetInteger_withNegativeValues() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("negativeKey", -123456);

    assertEquals(-123456, NamedLists.getInteger(namedList, "negativeKey"));
  }

  @Test
  void testGetLong_withZeroValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("zeroKey", 0);

    assertEquals(0L, NamedLists.getLong(namedList, "zeroKey"));
  }

  @Test
  void testGetFloat_withZeroValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("zeroKey", 0.0f);

    assertEquals(0.0f, NamedLists.getFloat(namedList, "zeroKey"));
  }

  @Test
  void testGetInteger_withZeroValue() {
    NamedList<Object> namedList = new NamedList<>();
    namedList.add("zeroKey", 0);

    assertEquals(0, NamedLists.getInteger(namedList, "zeroKey"));
  }
}
