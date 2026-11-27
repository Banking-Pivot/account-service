package com.banking.accountservice.infrastructure.adapter.in.rest;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountBalanceResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.DailyAverageBalanceResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.OperationResponse;
import com.banking.accountservice.support.PostgresIntegrationTest;
import com.banking.accountservice.support.StubGateway;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Journey 5: terms and eligibility come from the product catalog of Product Service, read through
 * the Gateway for every operation.
 */
class ProductCatalogApiTest extends PostgresIntegrationTest {

  @Nested
  class TermsOfTheCatalog {

    @Test
    void openingMinimumIsTheOneInTheCatalog() {
      UUID customer = personalCustomer();
      assertRuleViolation(
          openRequest("FIXED_TERM", "PEN", customer, "500.00"), "OPENING_MINIMUM_NOT_MET");

      GATEWAY.changeProduct(
          "FIXED_TERM", json -> json.replace("\"PEN\":1000.00", "\"PEN\":500.00"));

      assertMoney(open("FIXED_TERM", "PEN", customer, "500.00").getBalance(), "500.00");
      assertRuleViolation(
          openRequest("FIXED_TERM", "USD", personalCustomer(), "299.99"),
          "OPENING_MINIMUM_NOT_MET");
    }

    @Test
    void aChangedFeeAndQuotaApplyToTheNextMovement() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      assertMoney(deposit(account.getId(), "10.00").getFee(), "0");

      GATEWAY.changeProduct(
          "SAVINGS",
          json ->
              json.replace("\"freeMonthlyMovements\":5", "\"freeMonthlyMovements\":1")
                  .replace("\"PEN\":2.50", "\"PEN\":3.20"));

      OperationResponse second = deposit(account.getId(), "10.00");
      assertMoney(second.getFee(), "3.20");
      assertMoney(second.getBalanceAfter(), "116.80");
      AccountBalanceResponse balance = balance(account.getId());
      assertThat(balance.getMonthlyUsage().getFreeMovementsRemaining()).isZero();
      assertMoney(balance.getMonthlyUsage().getNextMovementFee(), "3.20");
    }

    @Test
    void aChangedMonthlyLimitRejectsTheNextMovement() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      deposit(account.getId(), "10.00");

      GATEWAY.changeProduct(
          "SAVINGS",
          json -> json.replace("\"monthlyMovementLimit\":10", "\"monthlyMovementLimit\":1"));

      assertRuleViolation(
          depositRequest(account.getId(), UUID.randomUUID(), "10.00"),
          "MONTHLY_MOVEMENT_LIMIT_REACHED");
      assertMoney(storedBalance(account.getId()), "110.00");
    }

    @Test
    void eachSideOfATransferUsesTheTermsOfItsOwnProduct() {
      UUID customer = personalCustomer();
      AccountResponse savings = openSavings(customer, "100.00");
      AccountResponse checking = open("CHECKING", "PEN", customer, "0");
      GATEWAY.changeProduct(
          "SAVINGS",
          json -> json.replace("\"freeMonthlyMovements\":5", "\"freeMonthlyMovements\":0"));

      OperationResponse transfer = transfer(savings.getId(), checking.getId(), "40.00");

      assertMoney(transfer.getFee(), "2.50");
      assertMoney(storedBalance(savings.getId()), "57.50");
      assertMoney(storedBalance(checking.getId()), "40.00");
    }

    @Test
    void aMinimumAverageAddedToAProductIsReportedForItsAccounts() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      assertThat(average(account.getId()).getRequiredMinimum()).isNull();

      GATEWAY.changeProduct(
          "SAVINGS",
          json ->
              json.replace(
                  "\"monthlyMovementLimit\":10",
                  "\"monthlyMovementLimit\":10,\"minimumDailyAverageBalance\":{\"PEN\":500.00,\"USD\":150.00}"));

      DailyAverageBalanceResponse average = average(account.getId());
      assertMoney(average.getRequiredMinimum(), "500.00");
      assertThat(average.getMeetsRequirement()).isFalse();
    }
  }

  @Nested
  class EligibilityOfTheCatalog {

    @Test
    void aProductTheCatalogOpensToCompaniesCanBeOpenedByThem() {
      UUID company = businessCustomer("STANDARD");
      assertRuleViolation(openRequest("SAVINGS", "PEN", company, "0"), "PRODUCT_NOT_ALLOWED");

      GATEWAY.changeProduct(
          "SAVINGS", json -> json.replace("[\"PERSONAL\"]", "[\"PERSONAL\",\"BUSINESS\"]"));

      AccountResponse opened = open("SAVINGS", "PEN", company, "0");
      assertThat(opened.getCustomerType().getValue()).isEqualTo("BUSINESS");
    }

    @Test
    void aProductThatStartsAskingForACreditCardChecksIt() {
      UUID customer = personalCustomer();
      GATEWAY.changeProduct(
          "SAVINGS",
          json -> json.replace("\"requiresCreditCard\":false", "\"requiresCreditCard\":true"));

      assertRuleViolation(openRequest("SAVINGS", "PEN", customer, "0"), "CREDIT_CARD_REQUIRED");

      GATEWAY.giveCreditCard(customer);
      open("SAVINGS", "PEN", customer, "0");
    }

    @Test
    void aRetiredProductCannotBeOpenedAndTheCustomerIsNotEvenLookedUp() {
      GATEWAY.retireProduct("SAVINGS");

      assertRuleViolation(
          openRequest("SAVINGS", "PEN", personalCustomer(), "0"), "PRODUCT_NOT_AVAILABLE");

      assertThat(GATEWAY.calls(StubGateway.CUSTOMERS)).isZero();
      assertThat(count("SELECT COUNT(*) FROM accounts", Map.of())).isZero();
    }

    @Test
    void accountsOfARetiredProductKeepOperatingUnderItsTerms() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      GATEWAY.retireProduct("SAVINGS");

      assertMoney(deposit(account.getId(), "25.00").getBalanceAfter(), "125.00");
      assertMoney(withdraw(account.getId(), "5.00").getBalanceAfter(), "120.00");
      assertThat(balance(account.getId()).getMonthlyUsage().getMovementLimit()).isEqualTo(10);
    }
  }

  @Nested
  class UnavailableCatalog {

    @Test
    void openingAnswers503AndWritesNothing() {
      UUID customer = personalCustomer();
      GATEWAY.fail(StubGateway.PRODUCTS, 500);

      assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

      assertThat(GATEWAY.calls(StubGateway.CUSTOMERS)).isZero();
      assertThat(count("SELECT COUNT(*) FROM accounts", Map.of())).isZero();
    }

    @Test
    void aMovementAnswers503AndItsOperationIdStaysFreeForTheRetry() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID operationId = UUID.randomUUID();
      GATEWAY.fail(StubGateway.PRODUCTS, 503);

      assertUnavailable(depositRequest(account.getId(), operationId, "10.00"));
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).as("only the opening deposit").isEqualTo(1);

      GATEWAY.recover(StubGateway.PRODUCTS);
      assertMoney(
          created(depositRequest(account.getId(), operationId, "10.00")).getBalanceAfter(),
          "110.00");
    }

    @Test
    void aCatalogFailureThatPassesIsRetriedAndTheMovementIsPosted() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      int callsBefore = GATEWAY.calls(StubGateway.PRODUCTS);
      GATEWAY.failTimes(StubGateway.PRODUCTS, 502, 1);

      assertMoney(deposit(account.getId(), "10.00").getBalanceAfter(), "110.00");

      assertThat(GATEWAY.calls(StubGateway.PRODUCTS))
          .as("one failure and the answer")
          .isEqualTo(callsBefore + 2);
    }

    @Test
    void transferAndBalanceAnswer503() {
      UUID customer = personalCustomer();
      AccountResponse savings = openSavings(customer, "100.00");
      AccountResponse checking = open("CHECKING", "PEN", customer, "0");
      GATEWAY.fail(StubGateway.PRODUCTS, 500);

      assertUnavailable(
          transferRequest(savings.getId(), UUID.randomUUID(), checking.getId(), "10.00"));
      assertUnavailable(
          webTestClient.get().uri("/api/v1/accounts/{id}/balance", savings.getId()).exchange());
      assertMoney(storedBalance(savings.getId()), "100.00");
      assertMoney(storedBalance(checking.getId()), "0");
    }

    @Test
    void aRepeatedOperationIsAnsweredFromItsRecordWithoutTheCatalog() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID operationId = UUID.randomUUID();
      OperationResponse original = created(depositRequest(account.getId(), operationId, "10.00"));
      GATEWAY.fail(StubGateway.PRODUCTS, 500);
      int callsBefore = GATEWAY.calls(StubGateway.PRODUCTS);

      OperationResponse replay =
          depositRequest(account.getId(), operationId, "10.00")
              .expectStatus()
              .isOk()
              .expectHeader()
              .valueEquals("Idempotent-Replayed", "true")
              .expectBody(OperationResponse.class)
              .returnResult()
              .getResponseBody();

      assertThat(replay).isEqualTo(original);
      assertThat(GATEWAY.calls(StubGateway.PRODUCTS)).isEqualTo(callsBefore);
    }

    @Test
    void readingAnAccountOrItsMovementsDoesNotNeedTheCatalog() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      GATEWAY.fail(StubGateway.PRODUCTS, 500);

      webTestClient
          .get()
          .uri("/api/v1/accounts/{id}", account.getId())
          .exchange()
          .expectStatus()
          .isOk();
      assertThat(movements(account.getId()).getItems()).hasSize(1);
    }

    @Test
    void aSlowCatalogTimesOutAfterTwoSeconds() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      GATEWAY.delay(StubGateway.PRODUCTS, Duration.ofSeconds(4));
      long start = System.nanoTime();

      assertUnavailable(depositRequest(account.getId(), UUID.randomUUID(), "10.00"));

      assertThat(Duration.ofNanos(System.nanoTime() - start))
          .isBetween(Duration.ofMillis(1900), Duration.ofMillis(3900));
      assertMoney(storedBalance(account.getId()), "100.00");
    }

    @Test
    void aMissingGatewayRouteOrAnUnknownProductIsUnavailableNotARuleViolation() {
      UUID customer = personalCustomer();
      GATEWAY.misroute(StubGateway.PRODUCTS);
      assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

      GATEWAY.recover(StubGateway.PRODUCTS);
      GATEWAY.removeProduct("SAVINGS");
      assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));
    }

    @Test
    void aCatalogAnswerThisServiceCannotApplyIsUnavailable() {
      UUID customer = personalCustomer();

      GATEWAY.changeProduct(
          "SAVINGS", json -> json.replace("\"family\":\"SAVINGS\"", "\"family\":\"CHECKING\""));
      assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

      GATEWAY.changeProduct(
          "CHECKING",
          json ->
              json.replace(
                  "\"movementFee\":{\"PEN\":1.00,\"USD\":0.30}", "\"movementFee\":{\"PEN\":1.00}"));
      assertUnavailable(openRequest("CHECKING", "PEN", customer, "0"));

      GATEWAY.changeProduct("FIXED_TERM", json -> json.replace(",\"operationDayOfMonth\":15", ""));
      assertUnavailable(openRequest("FIXED_TERM", "PEN", customer, "1000.00"));

      assertThat(count("SELECT COUNT(*) FROM accounts", Map.of())).isZero();
    }

    @Test
    void openCircuitAnswersWithoutCallingTheCatalog() {
      UUID customer = personalCustomer();
      GATEWAY.fail(StubGateway.PRODUCTS, 503);
      for (int i = 0; i < 5; i++) {
        assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));
      }
      assertThat(GATEWAY.calls(StubGateway.PRODUCTS)).as("5 requests of 3 attempts").isEqualTo(15);

      assertUnavailable(openRequest("SAVINGS", "PEN", customer, "0"));

      assertThat(GATEWAY.calls(StubGateway.PRODUCTS)).as("circuit open").isEqualTo(15);
    }

    private void assertUnavailable(WebTestClient.ResponseSpec response) {
      response
          .expectStatus()
          .isEqualTo(503)
          .expectBody()
          .jsonPath("$.code")
          .isEqualTo("DEPENDENCY_UNAVAILABLE")
          .jsonPath("$.message")
          .isEqualTo("Product Service is unavailable. Nothing was written; retry later.");
    }
  }

  private DailyAverageBalanceResponse average(UUID accountId) {
    return webTestClient
        .get()
        .uri("/api/v1/accounts/{id}/daily-average-balance", accountId)
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(DailyAverageBalanceResponse.class)
        .returnResult()
        .getResponseBody();
  }
}
