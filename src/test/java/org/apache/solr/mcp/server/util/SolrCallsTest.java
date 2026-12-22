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
package org.apache.solr.mcp.server.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.solr.client.solrj.RemoteSolrException;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.common.SolrErrorWrappingException;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.mcp.server.solrj.SolrCalls.SolrCall;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link SolrCalls}, with each failure built by SolrJ 10's own constructors so the
 * messages are the ones {@code HttpJdkSolrClient} really produces.
 */
class SolrCallsTest {

  private static final String OPERATION = "Doing the thing failed";

  private static final String NOT_FOUND = "collection 'books' was not found";

  /** The request URL SolrJ quotes as the remote host; none of it may reach the client. */
  private static final String HOST = "http://solr-node-1.internal:8983/solr/books";

  private static final String OTHER_NODE =
      "http://solr-node-2.internal:8983/solr/books_shard1_replica_n1";

  private static final String HOST_NAME = "solr-node";

  private static final String UNDEFINED_FIELD = "undefined field bogus";

  /** Solr 10's message for a facet on a field the schema does not define. */
  private static final String UNDEFINED_FIELD_X = "undefined field: \"x\"";

  /** The {@code errorClass} Solr 10 sends for most of its errors. */
  private static final String SOLR_EXCEPTION = SolrException.class.getName();

  private static final String SERVER_ERROR = "Server error writing document";

  private static final String LIST_FIELDS_HINT = ". Hint: call list-fields.";

  /** What {@code HttpSolrClientBase.checkContentType} writes before a non-JSON body. */
  private static final String EXPECTED_JSON =
      "Expected mime type in [application/json, text/plain] but got text/html. ";

  /** Solr 9.9's body for a request to a collection that does not exist. */
  private static final String SOLR_NOT_FOUND_PAGE =
      "<p>Searching for Solr?<br/>You must type the correct path.<br/>Solr will respond.</p>";

  /** Jetty's error page for a 401 from Solr's BasicAuth plugin. */
  private static final String JETTY_401_PAGE =
      """
      <html>
      <head>
      <meta http-equiv="Content-Type" content="text/html;charset=utf-8"/>
      <title>Error 401 Bad credentials</title>
      </head>
      <body><h2>HTTP ERROR 401 Bad credentials</h2>
      <table>
      <tr><th>URI:</th><td>/solr/admin/collections</td></tr>
      <tr><th>STATUS:</th><td>401</td></tr>
      <tr><th>MESSAGE:</th><td>Bad credentials</td></tr>
      </table>
      </body>
      </html>
      """;

  /** Throws {@code failure} from a Solr call and returns what the client would be told. */
  private static RuntimeException translated(Exception failure) {
    return translated(failure, SolrCalls.ReasonHint.NONE);
  }

  private static RuntimeException translated(Exception failure, SolrCalls.ReasonHint hint) {
    final RuntimeException thrown =
        assertThrows(
            RuntimeException.class,
            () ->
                SolrCalls.call(
                    OPERATION,
                    NOT_FOUND,
                    hint,
                    () -> {
                      throwAs(failure);
                      return "never returned";
                    }));
    assertThat(thrown.getCause())
        .as("Spring AI appends the root cause's message, which quotes the Solr URL")
        .isNull();
    assertThat(thrown.getMessage())
        .startsWith(OPERATION + ": ")
        .doesNotContain(SolrCalls.REMOTE_ERROR_PREFIX)
        .doesNotContain("http://")
        .doesNotContain("https://")
        .doesNotContain(HOST_NAME)
        .doesNotContain("/solr/")
        .doesNotContain("<html")
        .doesNotContain("<p>");
    return thrown;
  }

  /** Throws one of the exceptions a {@link SolrCall} may throw. */
  private static void throwAs(Exception failure) throws SolrServerException, IOException {
    switch (failure) {
      case SolrServerException solrServerException -> throw solrServerException;
      case IOException ioException -> throw ioException;
      case RuntimeException runtimeException -> throw runtimeException;
      default -> throw new AssertionError("not a Solr call failure: " + failure);
    }
  }

  @Test
  void returnsTheResultOfACallThatSucceeds() {
    assertThat(SolrCalls.call(OPERATION, NOT_FOUND, () -> "result")).isEqualTo("result");
  }

  @Test
  void leavesAFailureThatIsNotSolrsUnchanged() {
    final IllegalArgumentException ownFailure = new IllegalArgumentException("blank name");
    assertThatThrownBy(
            () ->
                SolrCalls.call(
                    OPERATION,
                    NOT_FOUND,
                    () -> {
                      throw ownFailure;
                    }))
        .isSameAs(ownFailure);
  }

  @Test
  void anHtmlNotFoundReportsTheCallersText() {
    // HttpSolrClientBase.checkContentType: Solr 9.9 answers a missing collection with this HTML
    // body, which SolrJ appends to its own text through the message constructor.
    final RemoteSolrException notFound =
        new RemoteSolrException(HOST, 404, EXPECTED_JSON + SOLR_NOT_FOUND_PAGE, null);

    assertThat(translated(notFound))
        .isInstanceOf(SolrCalls.NotFoundException.class)
        .hasMessage(OPERATION + ": " + NOT_FOUND);
  }

  /** Only a 404 is a {@code NotFoundException}; another refusal is a plain argument error. */
  @Test
  void aBadRequestIsNotANotFound() {
    final RemoteSolrException badRequest =
        new RemoteSolrException(HOST, 400, EXPECTED_JSON + "<html>bad</html>", null);

    assertThat(translated(badRequest))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(SolrCalls.NotFoundException.class);
  }

  @Test
  void anHtmlUnauthorizedPageSaysAccessWasDeniedWithoutThePage() {
    // Jetty's error page for a 401, which names the request path.
    final RemoteSolrException unauthorized =
        new RemoteSolrException(HOST, 401, EXPECTED_JSON + JETTY_401_PAGE, null);

    assertThat(translated(unauthorized))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.ACCESS_DENIED);
  }

  @Test
  void aForbiddenStatusWithoutABodySaysAccessWasDenied() {
    // HttpSolrClientBase: a non-OK status with no response parser or content type.
    final RemoteSolrException forbidden =
        new RemoteSolrException(HOST, 403, "non ok status: 403, message:Forbidden", null);

    assertThat(translated(forbidden))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.ACCESS_DENIED);
  }

  @Test
  void aRefusalSolrJWroteItselfGetsTheFixedStatusTextAndTheHint() {
    final List<String> seen = new ArrayList<>();
    final SolrCalls.ReasonHint hint =
        (statusCode, reason) -> {
          seen.add(statusCode + "[" + reason + "]");
          return LIST_FIELDS_HINT;
        };
    for (String solrJText :
        List.of(
            EXPECTED_JSON + "<html><body><h2>HTTP ERROR 400</h2>URI: /solr/books/select</body>",
            // HttpSolrClientBase: a non-200 JSON response without an error object.
            "Bad Request\nrequest: GET")) {
      final RemoteSolrException refused = new RemoteSolrException(HOST, 400, solrJText, null);

      final RuntimeException thrown = translated(refused, hint);

      assertThat(thrown)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage(OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(400) + LIST_FIELDS_HINT);
      assertThat(thrown.getMessage()).doesNotContain("<").doesNotContain("/solr/");
    }
    assertThat(seen).containsExactly("400[]", "400[]");
  }

  @Test
  void anHtmlServerErrorGetsTheFixedStatusTextWithoutThePage() {
    // HttpSolrClientBase.checkContentType through the message constructor: Jetty's or a proxy's
    // HTML page for a server error.
    for (int statusCode : List.of(500, 503)) {
      final RemoteSolrException failed =
          new RemoteSolrException(
              HOST,
              statusCode,
              EXPECTED_JSON
                  + "<html><head><title>Error "
                  + statusCode
                  + " Server Error</title></head><body>URI: /solr/books/update</body></html>",
              null);

      assertThat(translated(failed))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              OPERATION
                  + ": "
                  + SolrCalls.STATUS_ERROR.formatted(statusCode)
                  + SolrCalls.SERVER_ERROR_HINT);
    }
  }

  @Test
  void aNonOkStatusWithoutABodyGetsTheFixedStatusText() {
    // HttpSolrClientBase: a non-OK status with no response parser or content type, as a proxy's
    // 502 can be.
    final RemoteSolrException badGateway =
        new RemoteSolrException(HOST, 502, "non ok status: 502, message:Bad Gateway", null);

    assertThat(translated(badGateway))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(
            OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(502) + SolrCalls.SERVER_ERROR_HINT);
  }

  @Test
  void aSolrExceptionThatSolrDidNotSendGetsTheFixedStatusText() {
    final SolrException clientSide =
        new SolrException(SolrException.ErrorCode.BAD_REQUEST, UNDEFINED_FIELD + " " + HOST);

    assertThat(translated(clientSide))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(400));
  }

  @Test
  void aRefusalFromSolrsErrorObjectCarriesSolrsReasonAndTheHint() {
    // HttpSolrClientBase: a non-200 response whose body has an "error" object.
    final List<String> seen = new ArrayList<>();
    final SolrCalls.ReasonHint hint =
        (statusCode, reason) -> {
          seen.add(statusCode + " " + reason);
          return LIST_FIELDS_HINT;
        };
    final RemoteSolrException refused =
        new RemoteSolrException(HOST, 400, Map.of("msg", UNDEFINED_FIELD, "code", 400));

    assertThat(translated(refused, hint))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + UNDEFINED_FIELD + LIST_FIELDS_HINT);
    assertThat(seen).containsExactly("400 " + UNDEFINED_FIELD);
  }

  @Test
  void anErrorObjectsErrorClassIsNotPassedOn() {
    // Solr 10 sends errorClass, and SolrJ puts it in front of msg in getMessage().
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST, 400, Map.of("errorClass", SOLR_EXCEPTION, "msg", UNDEFINED_FIELD_X, "code", 400));

    assertThat(refused.getMessage()).contains(SOLR_EXCEPTION);
    assertThat(translated(refused))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + UNDEFINED_FIELD_X)
        .message()
        .doesNotContain("Exception");
  }

  @Test
  void anErrorObjectParsedAsANamedListGivesTheSameReason() {
    final NamedList<Object> error = new NamedList<>();
    error.add("errorClass", SOLR_EXCEPTION);
    error.add("msg", UNDEFINED_FIELD_X);
    error.add("code", 400);

    assertThat(translated(new RemoteSolrException(HOST, 400, error)))
        .hasMessage(OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + UNDEFINED_FIELD_X);
  }

  @Test
  void aSchemaCommandErrorKeepsEachCommandsErrorMessages() {
    // Solr 10's Schema API: msg is the summary; each command's errors are in details.
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST,
            400,
            Map.of(
                "errorClass",
                SolrErrorWrappingException.class.getName(),
                "msg",
                "error processing commands",
                "details",
                List.of(
                    Map.of(
                        "add-field",
                        Map.of("name", "title", "type", "string"),
                        "errorMessages",
                        List.of("Field 'title' already exists.")))));

    assertThat(translated(refused).getMessage())
        .startsWith(OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + "error processing commands")
        .contains("Field 'title' already exists.")
        .doesNotContain("Exception");
  }

  @Test
  void anErrorObjectWithoutAMessageGetsTheFixedStatusText() {
    // RemoteSolrException keeps no suffix, so its message is "Error from server at <host>" alone.
    final RemoteSolrException refused = new RemoteSolrException(HOST, 400, Map.of("code", 400));

    assertThat(translated(refused))
        .hasMessage(OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(400));
  }

  @Test
  void aRefusalDropsANestedNodesHost() {
    // Solr 9: a node that forwarded the request sends no errorClass, and its msg quotes the other
    // node's RemoteSolrException message, "Error from server at <host>: <msg>".
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST,
            400,
            Map.of("msg", SolrCalls.REMOTE_ERROR_PREFIX + OTHER_NODE + ": " + UNDEFINED_FIELD));

    assertThat(translated(refused))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + UNDEFINED_FIELD);
  }

  @Test
  void aForwardedRefusalGivesTheOtherNodesReason() {
    // Solr 10: a node that forwarded the request reports the other node's RemoteSolrException,
    // whose msg is only "Error from server at <host>"; the other node's error object is in details.
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST,
            400,
            Map.of(
                "errorClass",
                RemoteSolrException.class.getName(),
                "msg",
                SolrCalls.REMOTE_ERROR_PREFIX + OTHER_NODE,
                "details",
                List.of(
                    Map.of(
                        "remoteHost",
                        OTHER_NODE,
                        "remoteError",
                        Map.of("errorClass", SOLR_EXCEPTION, "msg", UNDEFINED_FIELD)))));

    assertThat(translated(refused))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(OPERATION + ": " + SolrCalls.SOLR_REASON_LEAD + UNDEFINED_FIELD);
  }

  @Test
  void aServerErrorGetsTheFixedStatusTextNotSolrsReason() {
    // A server-side reason names Solr's internals: node names, ZooKeeper hosts, paths.
    for (int statusCode : List.of(500, 503)) {
      final RemoteSolrException failed =
          new RemoteSolrException(
              HOST,
              statusCode,
              Map.of(
                  "errorClass",
                  SOLR_EXCEPTION,
                  "msg",
                  SERVER_ERROR
                      + " on 10.0.0.5:8983_solr, zkHost zk1.internal:2181/solr,"
                      + " core at /var/solr/data/books_shard1_replica_n1"));

      assertThat(translated(failed))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              OPERATION
                  + ": "
                  + SolrCalls.STATUS_ERROR.formatted(statusCode)
                  + SolrCalls.SERVER_ERROR_HINT)
          .message()
          .doesNotContain(SERVER_ERROR)
          .doesNotContain("8983")
          .doesNotContain("zk1")
          .doesNotContain("/var/solr");
    }
  }

  @Test
  void aForwardedServerErrorGetsTheFixedStatusText() {
    final RemoteSolrException failed =
        new RemoteSolrException(
            HOST,
            500,
            Map.of(
                "errorClass",
                RemoteSolrException.class.getName(),
                "msg",
                SolrCalls.REMOTE_ERROR_PREFIX + OTHER_NODE,
                "details",
                List.of(
                    Map.of(
                        "remoteHost",
                        OTHER_NODE,
                        "remoteError",
                        Map.of("errorClass", SOLR_EXCEPTION, "msg", SERVER_ERROR)))));

    assertThat(translated(failed))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(
            OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(500) + SolrCalls.SERVER_ERROR_HINT);
  }

  @Test
  void aNodeNameInSolrsReasonIsReplaced() {
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST,
            400,
            Map.of("msg", "No replica of books on solr-node-2.internal:8983_solr is active"));

    assertThat(translated(refused).getMessage())
        .endsWith(SolrCalls.SOLR_REASON_LEAD + "No replica of books on <node> is active");
  }

  @Test
  void aUrlWithAnUppercaseSchemeIsReplaced() {
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST, 400, Map.of("msg", "Could not fetch HTTPS://configs.internal/schema.xml now"));

    assertThat(translated(refused).getMessage())
        .endsWith(SolrCalls.SOLR_REASON_LEAD + "Could not fetch <url> now")
        .doesNotContainIgnoringCase("https://");
  }

  @Test
  void aForwardedRequestsErrorWithoutAMessageGetsTheFixedStatusText() {
    final RemoteSolrException failed =
        new RemoteSolrException(
            HOST,
            500,
            Map.of(
                "errorClass",
                RemoteSolrException.class.getName(),
                "msg",
                SolrCalls.REMOTE_ERROR_PREFIX + OTHER_NODE,
                "details",
                List.of(
                    Map.of(
                        "remoteHost",
                        OTHER_NODE,
                        "remoteError",
                        Map.of("errorClass", SOLR_EXCEPTION)))));

    assertThat(translated(failed))
        .hasMessage(
            OPERATION + ": " + SolrCalls.STATUS_ERROR.formatted(500) + SolrCalls.SERVER_ERROR_HINT);
  }

  @Test
  void anyOtherUrlInSolrsReasonIsReplaced() {
    final RemoteSolrException refused =
        new RemoteSolrException(
            HOST,
            400,
            Map.of("msg", "Could not fetch https://configs.internal/managed-schema.xml now"));

    assertThat(translated(refused).getMessage())
        .endsWith(SolrCalls.SOLR_REASON_LEAD + "Could not fetch <url> now");
  }

  @Test
  void aTimeoutSaysSolrDidNotAnswerInTime() {
    // HttpJdkSolrClient.requestWithBaseUrl wraps the JDK client's HttpTimeoutException.
    for (HttpTimeoutException timeout :
        List.of(
            new HttpTimeoutException("request timed out"),
            new HttpConnectTimeoutException("HTTP connect timed out"))) {
      final SolrServerException timedOut =
          new SolrServerException(
              "Timeout occurred while waiting response from server at: " + HOST + "/select",
              timeout);

      assertThat(translated(timedOut))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(OPERATION + ": " + SolrCalls.TIMED_OUT);
    }
  }

  @Test
  void anyOtherConnectionFailureSaysSolrCouldNotBeReached() {
    for (Exception unreachable :
        List.of(
            // HttpJdkSolrClient lets the JDK client's IOException through unwrapped.
            new ConnectException("Connection refused"),
            new IOException("Connection reset talking to " + HOST),
            // ...and wraps a RuntimeException, such as an invalid URI, in a SolrServerException.
            new SolrServerException(new IllegalArgumentException("Illegal character in " + HOST)),
            new SolrServerException("Server at " + HOST + " sent back a redirect (302)."))) {

      assertThat(translated(unreachable))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(OPERATION + ": " + SolrCalls.UNREACHABLE);
    }
  }

  @Test
  void collectionNotFoundNamesTheCollectionAndListCollections() {
    assertThat(SolrCalls.collectionNotFound("books"))
        .isEqualTo("collection 'books' was not found" + SolrCalls.LIST_COLLECTIONS_HINT);
  }

  @Test
  void anInvalidCollectionNameStatesTheRuleAndTheHint() {
    assertThatThrownBy(() -> SolrCalls.requireCollectionName("-bad"))
        .isInstanceOf(SolrCalls.NotFoundException.class)
        .hasMessage(
            "Invalid collection: [-bad]. collection names must consist entirely of periods,"
                + " underscores, hyphens, and alphanumerics as well as not start with a hyphen"
                + SolrCalls.LIST_COLLECTIONS_HINT);
  }

  /** Solr takes a comma-separated list in the path, so a caller may try one; an alias does it. */
  @Test
  void aListOfCollectionsIsPointedToAnAlias() {
    assertThatThrownBy(() -> SolrCalls.requireCollectionName("books,films"))
        .isInstanceOf(SolrCalls.NotFoundException.class)
        .hasMessageEndingWith(SolrCalls.LIST_COLLECTIONS_HINT + SolrCalls.ALIAS_HINT);
  }
}
