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

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;
import org.apache.solr.mcp.server.indexing.documentcreator.DocumentProcessingException;
import org.springframework.util.xml.StaxUtils;

/**
 * Keeps the XML indexing tool to Solr {@code <add>} blocks. Solr's update XML grammar is a command
 * language: {@code <delete>}, {@code <commit>}, {@code <optimize>} and {@code <rollback>} go to the
 * same endpoint as {@code <add>}, and Solr acts on them wherever they appear, inside an {@code
 * <add>} included. So the whole document is checked, not only its root.
 *
 * <p>The checked payload is not sent as given but written out again from what was parsed. Solr
 * parses with Woodstox and this class with the JDK's parser, and the two can disagree: in an XML
 * 1.1 document the JDK misses the end of a CDATA section at {@code ]]]>}, so it reads as text a
 * {@code <delete>} that Solr would run. Written out again, whatever was read as text is escaped,
 * and Solr can find no element this class did not see.
 */
final class SolrUpdateXml {

  /**
   * Spring's defensive factory: DTD support off, external entities off, and a no-op {@code
   * XMLResolver}. Shared because {@link XMLInputFactory#newFactory()} runs a {@code ServiceLoader}
   * scan of the whole classpath on every call. Configured once here and never reconfigured, which
   * is the sharing contract StAX requires — see Spring's own {@code XmlEventDecoder}, which holds
   * this factory in a static field and reads from it concurrently.
   */
  private static final XMLInputFactory INPUT_FACTORY = StaxUtils.createDefensiveInputFactory();

  private static final String ADD = "add";

  /** The elements that make up an {@code <add>} block; anything else is a command or a mistake. */
  private static final Set<String> ALLOWED_ELEMENTS = Set.of(ADD, "doc", "field");

  private SolrUpdateXml() {}

  /**
   * Reads all of {@code xml} with a hardened StAX parser (no DTD, no external entities), checks
   * that it is one {@code <add>} block and nothing else, and writes that block out again. Comments,
   * processing instructions, the XML declaration and namespaces are dropped; Solr ignores them.
   *
   * @return the {@code <add>} block to send to Solr
   * @throws DocumentProcessingException if the input is blank, is not well-formed, carries a
   *     DOCTYPE, or holds any element other than {@code <add>}, {@code <doc>} and {@code <field>}
   */
  static String rewriteAddBlock(String xml) {
    if (xml.isBlank()) {
      throw new DocumentProcessingException("XML input cannot be empty");
    }
    try {
      XMLStreamReader reader = INPUT_FACTORY.createXMLStreamReader(new StringReader(xml));
      try {
        // nextTag() skips the prolog, comments and whitespace and throws on
        // anything else before the root, a DOCTYPE included.
        reader.nextTag();
        if (!ADD.equals(reader.getLocalName())) {
          throw notAccepted(reader.getLocalName());
        }
        StringWriter addBlock = new StringWriter(xml.length());
        XMLStreamWriter writer =
            XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(addBlock);
        writeStartElement(reader, writer);
        while (reader.hasNext()) {
          switch (reader.next()) {
            case XMLStreamConstants.START_ELEMENT -> writeStartElement(reader, writer);
            case XMLStreamConstants.END_ELEMENT -> writer.writeEndElement();
            case XMLStreamConstants.CHARACTERS,
                XMLStreamConstants.CDATA,
                XMLStreamConstants.SPACE ->
                writeText(reader.getText(), writer);
            default -> {
              // Comments and processing instructions mean nothing to Solr.
            }
          }
        }
        writer.close();
        return addBlock.toString();
      } finally {
        reader.close();
      }
    } catch (XMLStreamException e) {
      throw new DocumentProcessingException("Failed to parse XML document", e);
    }
  }

  private static void writeStartElement(XMLStreamReader reader, XMLStreamWriter writer)
      throws XMLStreamException {
    String element = reader.getLocalName();
    if (!ALLOWED_ELEMENTS.contains(element)) {
      throw notAccepted(element);
    }
    writer.writeStartElement(element);
    for (int i = 0; i < reader.getAttributeCount(); i++) {
      writer.writeAttribute(reader.getAttributeLocalName(i), reader.getAttributeValue(i));
    }
  }

  /**
   * Writes {@code text} escaped. The writer leaves a carriage return as it is, and a parser reads a
   * bare one as a line feed, so it is written as a character reference to keep the value.
   */
  private static void writeText(String text, XMLStreamWriter writer) throws XMLStreamException {
    int start = 0;
    for (int cr = text.indexOf('\r'); cr >= 0; cr = text.indexOf('\r', start)) {
      writer.writeCharacters(text.substring(start, cr));
      writer.writeEntityRef("#13");
      start = cr + 1;
    }
    writer.writeCharacters(text.substring(start));
  }

  private static DocumentProcessingException notAccepted(String element) {
    return new DocumentProcessingException(
        "XML input must be a Solr <add> block containing <doc>"
            + " elements; <"
            + element
            + "> is not accepted by this tool");
  }
}
