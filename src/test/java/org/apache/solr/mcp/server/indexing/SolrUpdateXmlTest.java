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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.apache.solr.mcp.server.indexing.documentcreator.DocumentProcessingException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Solr's update XML grammar carries {@code <delete>}, {@code <commit>} and {@code <optimize>} on
 * the same endpoint as {@code <add>}. These tests pin what the server does with an XML payload
 * before forwarding it: refuse anything that is not an {@code <add>} block, and write the block out
 * again so that Solr finds no element the check did not see.
 */
class SolrUpdateXmlTest {

  @Test
  void addBlockIsAccepted() {
    assertThatCode(
            () ->
                SolrUpdateXml.rewriteAddBlock(
                    """
				<?xml version="1.0" encoding="UTF-8"?>
				<!-- shows -->
				<add>
				  <doc>
				    <field name="id">1</field>
				    <field name="genres">a</field>
				    <field name="genres">b</field>
				  </doc>
				</add>
				"""))
        .doesNotThrowAnyException();
  }

  @Test
  void commandsOtherThanAddAreRejected() {
    for (String command :
        List.of(
            "<delete><query>*:*</query></delete>",
            "<commit/>",
            "<optimize/>",
            "<rollback/>",
            "<shows><show><id>x</id></show></shows>")) {
      assertThatThrownBy(() -> SolrUpdateXml.rewriteAddBlock(command))
          .as(command)
          .isInstanceOf(DocumentProcessingException.class)
          .hasMessageContaining("<add>");
    }
  }

  @Test
  void doctypeIsRejectedSoEntitiesCanNeverResolve() {
    String xxe =
        """
				<!DOCTYPE add [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
				<add><doc><field name="id">&xxe;</field></doc></add>
				""";
    assertThatThrownBy(() -> SolrUpdateXml.rewriteAddBlock(xxe))
        .isInstanceOf(DocumentProcessingException.class);
  }

  @Test
  void blankAndUnparseableInputAreRejected() {
    assertThatThrownBy(() -> SolrUpdateXml.rewriteAddBlock("  "))
        .isInstanceOf(DocumentProcessingException.class)
        .hasMessage("XML input cannot be empty");
    assertThatThrownBy(() -> SolrUpdateXml.rewriteAddBlock("not xml at all"))
        .isInstanceOf(DocumentProcessingException.class);
  }

  /** Solr acts on a command wherever it appears, so the check cannot stop at the root. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "<add><delete><query>*:*</query></delete></add>",
        "<add><doc><field name='id'>1</field></doc><delete><id>1</id></delete></add>",
        "<add xmlns:x='urn:x'><x:delete><id>1</id></x:delete></add>",
        "<add><commit/></add>",
        "<add><rollback/></add>",
        "<add><doc><optimize/></doc></add>",
        "<add></add><delete><query>*:*</query></delete>"
      })
  void aCommandAnywhereInTheDocumentIsRejected(String xml) {
    assertThatThrownBy(() -> SolrUpdateXml.rewriteAddBlock(xml))
        .isInstanceOf(DocumentProcessingException.class);
  }

  @Test
  void nestedDocumentsAndCommandsQuotedAsTextAreAccepted() {
    assertThatCode(
            () ->
                SolrUpdateXml.rewriteAddBlock(
                    "<add><doc><field name='kids'><doc><field name='id'>2</field></doc></field>"
                        + "<field name='t'><![CDATA[<delete/>]]> &lt;delete/&gt;</field></doc></add>"))
        .doesNotThrowAnyException();
  }

  /**
   * The JDK parser reads this command as text and Solr's parser as an element, so it is escaped.
   */
  @Test
  void aCommandReadAsTextIsEscaped() {
    assertThat(
            SolrUpdateXml.rewriteAddBlock(
                "<?xml version='1.1'?><add><![CDATA[]]]>"
                    + "<delete><query>*:*</query></delete>]]></add>"))
        .doesNotContain("<delete", "<query", "CDATA", "<?xml")
        .contains("&lt;delete&gt;");
  }

  @Test
  void attributesAndTextAreKept() {
    assertThat(
            SolrUpdateXml.rewriteAddBlock(
                "<!-- c --><add commitWithin='5'><?p x?><doc><field name='a&lt;&quot;' update='set'>"
                    + "1&#13;&amp;<![CDATA[<b>]]></field></doc></add>"))
        .isEqualTo(
            "<add commitWithin=\"5\"><doc><field name=\"a&lt;&quot;\" update=\"set\">"
                + "1&#13;&amp;&lt;b&gt;</field></doc></add>");
  }
}
