package com.banking.accountservice.infrastructure.correlation;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.banking.accountservice.support.PostgresIntegrationTest;
import com.banking.accountservice.support.StubGateway;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The correlation identifier of a request over HTTP: header, error body, outgoing calls, logs. */
class CorrelationIdApiTest extends PostgresIntegrationTest {

  private static final String RECEIVED = "order-2026.11_20-A";
  private static final String GUARD_LOGGER =
      "com.banking.accountservice.infrastructure.adapter.out.http.DependencyGuard";

  @Test
  void theIdentifierReceivedGoesBackInTheHeaderAndInTheErrorBody() {
    WebTestClient.ResponseSpec response =
        webTestClient
            .get()
            .uri("/api/v1/accounts/{id}", UUID.randomUUID())
            .header(CorrelationId.HEADER, RECEIVED)
            .exchange();

    response
        .expectStatus()
        .isNotFound()
        .expectHeader()
        .valueEquals(CorrelationId.HEADER, RECEIVED)
        .expectBody()
        .jsonPath("$.traceId")
        .isEqualTo(RECEIVED);
  }

  @Test
  void aRequestWithoutIdentifierGetsANewOne() {
    String first = generatedFor(webTestClient.get().uri("/api/v1/accounts"));
    String second = generatedFor(webTestClient.get().uri("/api/v1/accounts"));

    assertThat(UUID.fromString(first)).isNotEqualTo(UUID.fromString(second));
  }

  @Test
  void anIdentifierThatCouldBreakALogLineIsReplaced() {
    String tooLong = "x".repeat(65);

    assertThat(generatedFor(headed(tooLong))).isNotEqualTo(tooLong);
    assertThat(generatedFor(headed("two words"))).isNotEqualTo("two words");
    assertThat(generatedFor(headed("{\"injected\":true}"))).doesNotContain("injected");
  }

  @Test
  void theCallsToOtherServicesCarryTheIdentifier() {
    Map<String, Object> body =
        Map.of(
            "product",
            "SAVINGS",
            "currency",
            "PEN",
            "primaryHolderId",
            personalCustomer(),
            "initialDeposit",
            0);

    webTestClient
        .post()
        .uri("/api/v1/accounts")
        .header(CorrelationId.HEADER, RECEIVED)
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(body)
        .exchange()
        .expectStatus()
        .isCreated()
        .expectHeader()
        .valueEquals(CorrelationId.HEADER, RECEIVED);

    assertThat(GATEWAY.correlationIds(StubGateway.PRODUCTS)).isNotEmpty().containsOnly(RECEIVED);
    assertThat(GATEWAY.correlationIds(StubGateway.CUSTOMERS)).isNotEmpty().containsOnly(RECEIVED);
  }

  @Test
  void aRetriedCallKeepsTheIdentifierInTheCallAndInTheLog() {
    UUID customer = personalCustomer();
    GATEWAY.failTimes(StubGateway.CUSTOMERS, 503, 1);
    webTestClient = webTestClient.mutate().defaultHeader(CorrelationId.HEADER, RECEIVED).build();
    ListAppender<ILoggingEvent> retries = new ListAppender<>();
    retries.start();
    Logger guard = (Logger) LoggerFactory.getLogger(GUARD_LOGGER);
    guard.addAppender(retries);

    try {
      open("SAVINGS", "PEN", customer, "0");
    } finally {
      guard.detachAppender(retries);
    }

    assertThat(GATEWAY.correlationIds(StubGateway.CUSTOMERS)).containsExactly(RECEIVED, RECEIVED);
    // The retry is logged from a timer thread: the identifier got there through the Reactor
    // Context, not through the thread that received the request.
    assertThat(retries.list)
        .hasSize(1)
        .allSatisfy(
            event ->
                assertThat(event.getMDCPropertyMap()).containsEntry(CorrelationId.KEY, RECEIVED));
  }

  private WebTestClient.RequestHeadersSpec<?> headed(String identifier) {
    return webTestClient.get().uri("/api/v1/accounts").header(CorrelationId.HEADER, identifier);
  }

  private static String generatedFor(WebTestClient.RequestHeadersSpec<?> request) {
    String identifier =
        request
            .exchange()
            .expectStatus()
            .isOk()
            .returnResult(Void.class)
            .getResponseHeaders()
            .getFirst(CorrelationId.HEADER);
    assertThat(identifier).matches("[0-9a-f-]{36}");
    return identifier;
  }
}
