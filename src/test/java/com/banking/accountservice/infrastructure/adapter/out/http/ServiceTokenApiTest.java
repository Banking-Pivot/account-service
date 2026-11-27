package com.banking.accountservice.infrastructure.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountResponse;
import com.banking.accountservice.support.PostgresIntegrationTest;
import com.banking.accountservice.support.StubGateway;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The token Account Service presents to the Gateway on its calls to other services: asked once,
 * kept until shortly before it expires, replaced when the Gateway refuses it, and what the caller
 * sees when there is no way to get one.
 */
class ServiceTokenApiTest extends PostgresIntegrationTest {

  private static final String CORRELATION = "open-2026.11_20-T";

  private int issuedBefore;

  /** The service starts each test without a usable token, whatever the tests before it did. */
  @BeforeEach
  void forgetTheTokens() {
    GATEWAY.revokeTokens();
    issuedBefore = GATEWAY.tokensIssued();
  }

  @Test
  void everyCallToAnotherServiceCarriesTheTokenOfThisOne() {
    UUID vip = vipCustomer();
    GATEWAY.giveCreditCard(vip);

    openWithCorrelation("VIP_SAVINGS", vip, "1000").expectStatus().isCreated();

    String token = "Bearer stub-token-" + (issuedBefore + 1);
    assertThat(GATEWAY.tokensIssued()).isEqualTo(issuedBefore + 1);
    assertThat(GATEWAY.authorizations(StubGateway.CUSTOMERS)).endsWith(token);
    assertThat(GATEWAY.authorizations(StubGateway.CREDITS)).endsWith(token);
    assertThat(GATEWAY.authorizations(StubGateway.PRODUCTS)).endsWith(token);
    // The request for the token goes without one and with the identifier of the request served.
    assertThat(GATEWAY.authorizations(StubGateway.SERVICE_TOKEN)).containsExactly("null");
    assertThat(GATEWAY.correlationIds(StubGateway.SERVICE_TOKEN)).containsExactly(CORRELATION);
  }

  @Test
  void keepsTheTokenUntilShortlyBeforeItExpires() {
    AccountResponse account = openSavings(personalCustomer(), "100.00");
    assertThat(GATEWAY.tokensIssued()).isEqualTo(issuedBefore + 1);

    // One minute before the hour the token lives: the service asks for the next one from there.
    clock.advance(Duration.ofSeconds(StubGateway.TOKEN_LIFETIME - 61));
    deposit(account.getId(), "10.00");
    assertThat(GATEWAY.tokensIssued()).as("still the first token").isEqualTo(issuedBefore + 1);

    clock.advance(Duration.ofSeconds(1));
    deposit(account.getId(), "10.00");
    deposit(account.getId(), "10.00");

    assertThat(GATEWAY.tokensIssued()).as("one new token").isEqualTo(issuedBefore + 2);
    assertThat(GATEWAY.authorizations(StubGateway.PRODUCTS))
        .endsWith("Bearer stub-token-" + (issuedBefore + 2));
  }

  @Test
  void aTokenTheGatewayRefusesIsReplacedAndTheCallRepeated() {
    AccountResponse account = openSavings(personalCustomer(), "100.00");
    GATEWAY.revokeTokens();
    int callsBefore = GATEWAY.calls(StubGateway.PRODUCTS);

    deposit(account.getId(), "10.00");

    assertThat(GATEWAY.tokensIssued()).isEqualTo(issuedBefore + 2);
    assertThat(GATEWAY.calls(StubGateway.PRODUCTS) - callsBefore)
        .as("the refused call and its repeat")
        .isEqualTo(2);
    List<String> sent = GATEWAY.authorizations(StubGateway.PRODUCTS);
    assertThat(sent.subList(sent.size() - 2, sent.size()))
        .containsExactly(
            "Bearer stub-token-" + (issuedBefore + 1), "Bearer stub-token-" + (issuedBefore + 2));
    assertMoney(storedBalance(account.getId()), "110.00");
  }

  @Test
  void aCallRefusedWithANewTokenTooIsNotRepeatedAgain() {
    UUID customer = personalCustomer();
    openSavings(personalCustomer(), "0");
    int callsBefore = GATEWAY.calls(StubGateway.CUSTOMERS);
    GATEWAY.fail(StubGateway.CUSTOMERS, 401);

    assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

    assertThat(GATEWAY.calls(StubGateway.CUSTOMERS) - callsBefore).isEqualTo(2);
    assertThat(GATEWAY.tokensIssued())
        .as("the token in use and the one asked after the 401")
        .isEqualTo(issuedBefore + 2);

    GATEWAY.recover(StubGateway.CUSTOMERS);
    openRequest("SAVINGS", "PEN", customer, "0").expectStatus().isCreated();
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 500})
  void withoutATokenTheOtherServiceCountsAsUnavailable(int status) {
    UUID customer = personalCustomer();
    openSavings(personalCustomer(), "0");
    // The token in use is long expired: the next call needs a new one.
    clock.advance(Duration.ofHours(2));
    int callsBefore = GATEWAY.calls(StubGateway.CUSTOMERS);
    int tokenCallsBefore = GATEWAY.calls(StubGateway.SERVICE_TOKEN);
    GATEWAY.fail(StubGateway.SERVICE_TOKEN, status);

    assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

    assertThat(GATEWAY.calls(StubGateway.CUSTOMERS) - callsBefore)
        .as("nothing is sent without a token")
        .isZero();
    assertThat(GATEWAY.calls(StubGateway.SERVICE_TOKEN) - tokenCallsBefore)
        .as("a refusal is final, a failure is retried")
        .isEqualTo(status == 401 ? 1 : 3);

    // The failure is not kept: the next request asks for a token again.
    GATEWAY.recover(StubGateway.SERVICE_TOKEN);
    openRequest("SAVINGS", "PEN", customer, "0").expectStatus().isCreated();
    assertThat(GATEWAY.tokensIssued()).isEqualTo(issuedBefore + 2);
  }

  private WebTestClient.ResponseSpec openWithCorrelation(
      String product, UUID holder, String deposit) {
    return webTestClient
        .post()
        .uri("/api/v1/accounts")
        .header("X-Correlation-ID", CORRELATION)
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(
            Map.of(
                "product",
                product,
                "currency",
                "PEN",
                "primaryHolderId",
                holder,
                "initialDeposit",
                deposit))
        .exchange();
  }

  private static void assertUnavailable(WebTestClient.ResponseSpec response) {
    response
        .expectStatus()
        .isEqualTo(503)
        .expectBody()
        .jsonPath("$.code")
        .isEqualTo("DEPENDENCY_UNAVAILABLE");
  }
}
