package com.banking.accountservice.infrastructure.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.MovementResponse;
import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.OperationResponse;
import com.banking.accountservice.support.KafkaProbe.Reply;
import com.banking.accountservice.support.PostgresIntegrationTest;
import com.banking.accountservice.support.StubGateway;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The commands of other services over a real Kafka broker: debit an account, reverse a debit,
 * credit an account, verify who holds it, where the answer goes, and what is answered, retried or
 * skipped when something goes wrong.
 */
class AccountCommandListenerTest extends PostgresIntegrationTest {

  private static final String CORRELATION = "payment-2026.11_20-K";
  private static final String LISTENER_LOGGER = AccountCommandListener.class.getName();

  @Autowired private ReactiveResilience4JCircuitBreakerFactory breakers;

  @Nested
  class Debit {

    @Test
    void isAWithdrawalAnsweredWithItsResult() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      UUID operationId = UUID.randomUUID();
      Map<String, Object> command = debit(transactionId, operationId, account.getId(), "40.00");
      command.put("description", "  Loan payment  ");

      Reply reply = answerTo(command);

      assertThat(reply.type()).isEqualTo("ACCOUNT_DEBITED");
      assertThat(reply.key()).isEqualTo(transactionId.toString());
      assertThat(reply.body().operationId()).isEqualTo(operationId);
      assertMoney(reply.body().amount(), "40.00");
      assertMoney(reply.body().fee(), "0");
      assertMoney(reply.body().balanceAfter(), "60.00");
      assertThat(reply.body().currency()).isEqualTo("PEN");
      assertThat(reply.body().occurredAt()).isEqualTo(clock.instant());
      assertThat(reply.json()).doesNotContain("\"code\"", "\"message\"");

      MovementResponse movement = movements(account.getId()).getItems().get(0);
      assertThat(movement.getType().getValue()).isEqualTo("WITHDRAWAL");
      assertThat(movement.getOperationId()).isEqualTo(operationId);
      assertThat(movement.getDescription()).isEqualTo("Loan payment");
      assertMoney(storedBalance(account.getId()), "60.00");
      assertThat(balance(account.getId()).getMonthlyUsage().getMovementsUsed()).isEqualTo(1);
    }

    @Test
    void chargesTheFeeOfAWithdrawalAfterTheFreeQuota() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      useTheFreeQuota(account.getId());

      Reply reply = answerTo(debit(account.getId(), "40.00"));

      assertThat(reply.type()).isEqualTo("ACCOUNT_DEBITED");
      assertMoney(reply.body().amount(), "40.00");
      assertMoney(reply.body().fee(), "2.50");
      assertMoney(reply.body().balanceAfter(), "107.50");
    }

    @Test
    void repeatedIsAnsweredWithTheSameResultAndMovesTheMoneyOnce() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      Map<String, Object> command =
          debit(transactionId, UUID.randomUUID(), account.getId(), "40.00");
      kafka().send(command, CORRELATION);
      Reply first = kafka().awaitReply(transactionId);
      clock.advance(Duration.ofHours(1));

      kafka().send(command, CORRELATION);
      List<Reply> replies = kafka().awaitReplies(transactionId, 2);

      assertThat(replies.get(1).json()).isEqualTo(first.json());
      assertThat(movementCount(account.getId())).isEqualTo(2);
      assertMoney(storedBalance(account.getId()), "60.00");
    }

    @Test
    void thatTheBalanceDoesNotCoverIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      UUID operationId = UUID.randomUUID();

      Reply reply = answerTo(debit(transactionId, operationId, account.getId(), "100.01"));

      assertThat(reply.type()).isEqualTo("ACCOUNT_DEBIT_REJECTED");
      assertThat(reply.key()).isEqualTo(transactionId.toString());
      assertThat(reply.body().operationId()).isEqualTo(operationId);
      assertThat(reply.code()).isEqualTo("INSUFFICIENT_FUNDS");
      assertThat(reply.body().message())
          .isEqualTo("The balance does not cover the amount and the fee.");
      assertThat(reply.json()).doesNotContain("\"amount\"", "\"balanceAfter\"", "\"fee\"");
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).as("only the opening deposit").isEqualTo(1);
    }

    @Test
    void inAnotherCurrencyIsRejectedAndWritesNothing() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      Map<String, Object> command = debit(account.getId(), "40.00");
      command.put("currency", "USD");

      Reply reply = answerTo(command);

      assertRejected(reply, "ACCOUNT_DEBIT_REJECTED", "CURRENCY_MISMATCH");
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).isEqualTo(1);
    }

    @Test
    void ofAnUnknownOrClosedAccountIsRejected() {
      AccountResponse closed = openSavings(personalCustomer(), "0");
      close(closed.getId());

      assertRejected(
          answerTo(debit(UUID.randomUUID(), "10.00")),
          "ACCOUNT_DEBIT_REJECTED",
          "ACCOUNT_NOT_FOUND");
      assertRejected(
          answerTo(debit(closed.getId(), "10.00")), "ACCOUNT_DEBIT_REJECTED", "ACCOUNT_CLOSED");
      assertThat(operationCount()).isZero();
    }

    @Test
    void withAnOperationIdUsedForOtherDataIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID operationId = UUID.randomUUID();
      created(depositRequest(account.getId(), operationId, "10.00"));

      Reply reply = answerTo(debit(UUID.randomUUID(), operationId, account.getId(), "10.00"));

      assertRejected(reply, "ACCOUNT_DEBIT_REJECTED", "OPERATION_ID_CONFLICT");
      assertMoney(storedBalance(account.getId()), "110.00");
    }

    @Test
    void thatIsMalformedIsRejectedLikeTheRestApiWould() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      Map<String, Object> zeroAmount = debit(account.getId(), "0");
      Map<String, Object> unknownCurrency = debit(account.getId(), "10.00");
      unknownCurrency.put("currency", "EUR");
      Map<String, Object> longDescription = debit(account.getId(), "10.00");
      longDescription.put("description", "x".repeat(141));

      assertRejected(answerTo(zeroAmount), "ACCOUNT_DEBIT_REJECTED", "INVALID_AMOUNT");
      assertRejected(answerTo(unknownCurrency), "ACCOUNT_DEBIT_REJECTED", "INVALID_REQUEST");
      assertRejected(answerTo(longDescription), "ACCOUNT_DEBIT_REJECTED", "INVALID_REQUEST");
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).isEqualTo(1);
    }
  }

  @Nested
  class Reversal {

    @Test
    void returnsTheAmountAndTheFeeWithoutUsingTheQuota() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      useTheFreeQuota(account.getId());
      UUID debitId = UUID.randomUUID();
      answerTo(debit(UUID.randomUUID(), debitId, account.getId(), "40.00"));
      clock.advance(Duration.ofMinutes(5));
      UUID transactionId = UUID.randomUUID();
      UUID reversalId = UUID.randomUUID();
      Map<String, Object> command = reversal(transactionId, reversalId, debitId, account.getId());
      command.put("description", "Payment rejected");

      Reply reply = answerTo(command);

      assertThat(reply.type()).isEqualTo("DEBIT_REVERSED");
      assertThat(reply.key()).isEqualTo(transactionId.toString());
      assertThat(reply.body().operationId()).isEqualTo(reversalId);
      assertMoney(reply.body().amount(), "42.50");
      assertMoney(reply.body().balanceAfter(), "150.00");
      assertThat(reply.body().occurredAt()).isEqualTo(clock.instant());
      assertThat(reply.json()).doesNotContain("\"fee\"", "\"currency\"", "\"code\"");

      MovementResponse movement = movements(account.getId()).getItems().get(0);
      assertThat(movement.getType().getValue()).isEqualTo("REVERSAL");
      assertThat(movement.getOperationId()).isEqualTo(reversalId);
      assertThat(movement.getDescription()).isEqualTo("Payment rejected");
      assertMoney(movement.getAmount(), "42.50");
      assertMoney(movement.getFee(), "0");
      assertMoney(movement.getBalanceAfter(), "150.00");
      assertMoney(storedBalance(account.getId()), "150.00");
      assertThat(balance(account.getId()).getMonthlyUsage().getMovementsUsed())
          .as("five deposits and the debit; the reversal is not counted")
          .isEqualTo(6);
      assertThat(
              count(
                  "SELECT COUNT(*) FROM operations WHERE id = :id AND operation_type = 'REVERSAL'"
                      + " AND reversed_operation_id = :debit",
                  Map.of("id", reversalId, "debit", debitId)))
          .isEqualTo(1);
    }

    @Test
    void repeatedIsAnsweredWithTheSameResultAndReturnsTheMoneyOnce() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID debitId = UUID.randomUUID();
      answerTo(debit(UUID.randomUUID(), debitId, account.getId(), "40.00"));
      UUID transactionId = UUID.randomUUID();
      Map<String, Object> command =
          reversal(transactionId, UUID.randomUUID(), debitId, account.getId());
      kafka().send(command, CORRELATION);
      Reply first = kafka().awaitReply(transactionId);
      clock.advance(Duration.ofHours(1));

      kafka().send(command, CORRELATION);
      List<Reply> replies = kafka().awaitReplies(transactionId, 2);

      assertThat(first.type()).isEqualTo("DEBIT_REVERSED");
      assertThat(replies.get(1).json()).isEqualTo(first.json());
      assertThat(movementCount(account.getId())).isEqualTo(3);
      assertMoney(storedBalance(account.getId()), "100.00");
    }

    @Test
    void ofAWithdrawalAlreadyReversedIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID debitId = UUID.randomUUID();
      answerTo(debit(UUID.randomUUID(), debitId, account.getId(), "40.00"));
      answerTo(reversal(UUID.randomUUID(), UUID.randomUUID(), debitId, account.getId()));

      Reply second =
          answerTo(reversal(UUID.randomUUID(), UUID.randomUUID(), debitId, account.getId()));

      assertRejected(second, "DEBIT_REVERSAL_REJECTED", "OPERATION_ALREADY_REVERSED");
      assertThat(movementCount(account.getId())).isEqualTo(3);
      assertMoney(storedBalance(account.getId()), "100.00");
    }

    @Test
    void onlyOfACompletedWithdrawalOfTheAccount() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      AccountResponse other = open("CHECKING", "PEN", personalCustomer(), "100.00");
      OperationResponse deposit = deposit(account.getId(), "10.00");
      OperationResponse withdrawalOfOther = withdraw(other.getId(), "10.00");

      assertRejected(
          answerTo(
              reversal(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), account.getId())),
          "DEBIT_REVERSAL_REJECTED",
          "OPERATION_NOT_FOUND");
      assertRejected(
          answerTo(
              reversal(
                  UUID.randomUUID(), UUID.randomUUID(), deposit.getOperationId(), account.getId())),
          "DEBIT_REVERSAL_REJECTED",
          "OPERATION_NOT_REVERSIBLE");
      assertRejected(
          answerTo(
              reversal(
                  UUID.randomUUID(),
                  UUID.randomUUID(),
                  withdrawalOfOther.getOperationId(),
                  account.getId())),
          "DEBIT_REVERSAL_REJECTED",
          "OPERATION_NOT_REVERSIBLE");
      assertMoney(storedBalance(account.getId()), "110.00");
      assertMoney(storedBalance(other.getId()), "90.00");
    }

    @Test
    void ofAClosedAccountIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "40.00");
      UUID debitId = UUID.randomUUID();
      answerTo(debit(UUID.randomUUID(), debitId, account.getId(), "40.00"));
      close(account.getId());

      Reply reply =
          answerTo(reversal(UUID.randomUUID(), UUID.randomUUID(), debitId, account.getId()));

      assertRejected(reply, "DEBIT_REVERSAL_REJECTED", "ACCOUNT_CLOSED");
      assertMoney(storedBalance(account.getId()), "0");
    }

    @Test
    void withAnOperationIdUsedForOtherDataIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID debitId = UUID.randomUUID();
      answerTo(debit(UUID.randomUUID(), debitId, account.getId(), "40.00"));

      Reply reply = answerTo(reversal(UUID.randomUUID(), debitId, debitId, account.getId()));

      assertRejected(reply, "DEBIT_REVERSAL_REJECTED", "OPERATION_ID_CONFLICT");
      assertMoney(storedBalance(account.getId()), "60.00");
    }
  }

  @Nested
  class Credit {

    @Test
    void isADepositAnsweredWithItsResult() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      UUID operationId = UUID.randomUUID();
      Map<String, Object> command = credit(transactionId, operationId, account.getId(), "40.00");
      command.put("description", "  Yanki payment  ");

      Reply reply = answerTo(command);

      assertThat(reply.type()).isEqualTo("ACCOUNT_CREDITED");
      assertThat(reply.key()).isEqualTo(transactionId.toString());
      assertThat(reply.body().operationId()).isEqualTo(operationId);
      assertThat(reply.body().accountId()).isEqualTo(account.getId());
      assertMoney(reply.body().amount(), "40.00");
      assertMoney(reply.body().fee(), "0");
      assertMoney(reply.body().balanceAfter(), "140.00");
      assertThat(reply.body().currency()).isEqualTo("PEN");
      assertThat(reply.body().occurredAt()).isEqualTo(clock.instant());
      assertThat(reply.json()).doesNotContain("code", "message", "customerId");

      MovementResponse movement = movements(account.getId()).getItems().get(0);
      assertThat(movement.getType().getValue()).isEqualTo("DEPOSIT");
      assertThat(movement.getOperationId()).isEqualTo(operationId);
      assertThat(movement.getDescription()).isEqualTo("Yanki payment");
      assertMoney(storedBalance(account.getId()), "140.00");
      assertThat(balance(account.getId()).getMonthlyUsage().getMovementsUsed()).isEqualTo(1);
    }

    @Test
    void chargesTheFeeOfADepositAfterTheFreeQuota() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      useTheFreeQuota(account.getId());

      Reply reply = answerTo(credit(account.getId(), "40.00"));

      assertThat(reply.type()).isEqualTo("ACCOUNT_CREDITED");
      assertMoney(reply.body().amount(), "40.00");
      assertMoney(reply.body().fee(), "2.50");
      assertMoney(reply.body().balanceAfter(), "187.50");
    }

    @Test
    void repeatedIsAnsweredWithTheSameResultAndMovesTheMoneyOnce() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      Map<String, Object> command =
          credit(transactionId, UUID.randomUUID(), account.getId(), "40.00");
      kafka().send(command, CORRELATION);
      Reply first = kafka().awaitReply(transactionId);
      clock.advance(Duration.ofHours(1));

      kafka().send(command, CORRELATION);
      List<Reply> replies = kafka().awaitReplies(transactionId, 2);

      assertThat(replies.get(1).json()).isEqualTo(first.json());
      assertThat(movementCount(account.getId())).isEqualTo(2);
      assertMoney(storedBalance(account.getId()), "140.00");
    }

    @Test
    void inAnotherCurrencyIsRejectedAndWritesNothing() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      UUID operationId = UUID.randomUUID();
      Map<String, Object> command = credit(transactionId, operationId, account.getId(), "40.00");
      command.put("currency", "USD");

      Reply reply = answerTo(command);

      assertRejected(reply, "ACCOUNT_CREDIT_REJECTED", "CURRENCY_MISMATCH");
      assertThat(reply.key()).isEqualTo(transactionId.toString());
      assertThat(reply.body().operationId()).isEqualTo(operationId);
      assertThat(reply.body().accountId()).isEqualTo(account.getId());
      assertThat(reply.json()).doesNotContain("amount", "balanceAfter", "fee");
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).isEqualTo(1);
    }

    @Test
    void ofAnUnknownOrClosedAccountIsRejected() {
      AccountResponse closed = openSavings(personalCustomer(), "0");
      close(closed.getId());

      assertRejected(
          answerTo(credit(UUID.randomUUID(), "10.00")),
          "ACCOUNT_CREDIT_REJECTED",
          "ACCOUNT_NOT_FOUND");
      assertRejected(
          answerTo(credit(closed.getId(), "10.00")), "ACCOUNT_CREDIT_REJECTED", "ACCOUNT_CLOSED");
      assertThat(operationCount()).isZero();
    }

    @Test
    void beyondTheMonthlyLimitOfTheProductIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      for (int i = 0; i < 10; i++) {
        deposit(account.getId(), "10.00");
      }
      BigDecimal before = storedBalance(account.getId());

      Reply reply = answerTo(credit(account.getId(), "10.00"));

      assertRejected(reply, "ACCOUNT_CREDIT_REJECTED", "MONTHLY_MOVEMENT_LIMIT_REACHED");
      assertThat(storedBalance(account.getId())).isEqualByComparingTo(before);
    }

    @Test
    void withAnOperationIdUsedForOtherDataIsRejected() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID operationId = UUID.randomUUID();
      created(withdrawRequest(account.getId(), operationId, "10.00"));

      Reply reply = answerTo(credit(UUID.randomUUID(), operationId, account.getId(), "10.00"));

      assertRejected(reply, "ACCOUNT_CREDIT_REJECTED", "OPERATION_ID_CONFLICT");
      assertMoney(storedBalance(account.getId()), "90.00");
    }

    @Test
    void thatIsMalformedIsRejectedLikeTheRestApiWould() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      Map<String, Object> zeroAmount = credit(account.getId(), "0");
      Map<String, Object> unknownCurrency = credit(account.getId(), "10.00");
      unknownCurrency.put("currency", "EUR");
      Map<String, Object> longDescription = credit(account.getId(), "10.00");
      longDescription.put("description", "x".repeat(141));

      assertRejected(answerTo(zeroAmount), "ACCOUNT_CREDIT_REJECTED", "INVALID_AMOUNT");
      assertRejected(answerTo(unknownCurrency), "ACCOUNT_CREDIT_REJECTED", "INVALID_REQUEST");
      assertRejected(answerTo(longDescription), "ACCOUNT_CREDIT_REJECTED", "INVALID_REQUEST");
      assertMoney(storedBalance(account.getId()), "100.00");
      assertThat(operationCount()).isEqualTo(1);
    }
  }

  @Nested
  class Verification {

    @Test
    void ofAnOpenAccountOfTheCustomerIsConfirmedAndWritesNothing() {
      UUID customer = personalCustomer();
      AccountResponse account = open("SAVINGS", "USD", customer, "100.00");
      UUID requestId = UUID.randomUUID();

      Reply reply = answerTo(verification(requestId, account.getId(), customer));

      assertThat(reply.type()).isEqualTo("ACCOUNT_VERIFIED");
      assertThat(reply.key()).isEqualTo(requestId.toString());
      assertThat(reply.body().accountId()).isEqualTo(account.getId());
      assertThat(reply.body().customerId()).isEqualTo(customer);
      assertThat(reply.body().currency()).isEqualTo("USD");
      assertThat(reply.body().documentType()).isEqualTo("DNI");
      assertThat(reply.body().documentNumber()).isEqualTo(GATEWAY.documentNumberOf(customer));
      assertThat(reply.json())
          .isEqualTo(
              "{\"type\":\"ACCOUNT_VERIFIED\",\"transactionId\":\"%s\",\"accountId\":\"%s\","
                      .formatted(requestId, account.getId())
                  + "\"customerId\":\"%s\",\"currency\":\"USD\",\"documentType\":\"DNI\","
                      .formatted(customer)
                  + "\"documentNumber\":\"%s\"}".formatted(GATEWAY.documentNumberOf(customer)));
      assertThat(operationCount()).as("only the opening deposit").isEqualTo(1);
      assertThat(movementCount(account.getId())).isEqualTo(1);
      assertThat(GATEWAY.overdueQueries()).as("only the opening asked about debt").isEqualTo(1);
    }

    @Test
    void ofACustomerThatIsInactiveOrUnknownToCustomerServiceIsRejected() {
      UUID inactive = personalCustomer();
      AccountResponse ofInactive = openSavings(inactive, "0");
      GATEWAY.deactivate(inactive);
      UUID unknown = personalCustomer();
      AccountResponse ofUnknown = openSavings(unknown, "0");
      GATEWAY.removeCustomer(unknown);
      UUID requestId = UUID.randomUUID();
      Map<String, Object> command = verification(requestId, ofInactive.getId(), inactive);
      command.put("requireNoOverdueDebt", true);
      int debtQueriesBefore = GATEWAY.overdueQueries();

      Reply reply = answerTo(command);

      assertRejected(reply, "ACCOUNT_VERIFICATION_REJECTED", "CUSTOMER_INACTIVE");
      assertThat(reply.json())
          .isEqualTo(
              "{\"type\":\"ACCOUNT_VERIFICATION_REJECTED\",\"transactionId\":\"%s\","
                      .formatted(requestId)
                  + "\"accountId\":\"%s\",\"code\":\"CUSTOMER_INACTIVE\","
                      .formatted(ofInactive.getId())
                  + "\"message\":\"Customer %s is not an active customer.\"}".formatted(inactive));
      assertRejected(
          answerTo(verification(ofUnknown.getId(), unknown)),
          "ACCOUNT_VERIFICATION_REJECTED",
          "CUSTOMER_INACTIVE");
      assertThat(GATEWAY.overdueQueries())
          .as("Credit Service is not asked about a customer that is refused anyway")
          .isEqualTo(debtQueriesBefore);
    }

    @Test
    void ofACustomerWithOverdueDebtIsRejectedOnlyWhenTheCommandAsksForIt() {
      UUID customer = personalCustomer();
      AccountResponse account = openSavings(customer, "0");
      GATEWAY.giveOverdueDebt(customer);
      int debtQueriesBefore = GATEWAY.overdueQueries();
      Map<String, Object> notAsking = verification(account.getId(), customer);
      Map<String, Object> explicitlyNotAsking = verification(account.getId(), customer);
      explicitlyNotAsking.put("requireNoOverdueDebt", false);
      UUID requestId = UUID.randomUUID();
      Map<String, Object> asking = verification(requestId, account.getId(), customer);
      asking.put("requireNoOverdueDebt", true);

      assertThat(answerTo(notAsking).type()).isEqualTo("ACCOUNT_VERIFIED");
      assertThat(answerTo(explicitlyNotAsking).type()).isEqualTo("ACCOUNT_VERIFIED");
      assertThat(GATEWAY.overdueQueries()).isEqualTo(debtQueriesBefore);

      Reply rejected = answerTo(asking);

      assertRejected(rejected, "ACCOUNT_VERIFICATION_REJECTED", "OVERDUE_DEBT");
      assertThat(rejected.json())
          .isEqualTo(
              "{\"type\":\"ACCOUNT_VERIFICATION_REJECTED\",\"transactionId\":\"%s\","
                      .formatted(requestId)
                  + "\"accountId\":\"%s\",\"code\":\"OVERDUE_DEBT\",".formatted(account.getId())
                  + "\"message\":\"Customer %s has overdue debt in a credit product.\"}"
                      .formatted(customer));
      assertThat(GATEWAY.overdueQueries()).isEqualTo(debtQueriesBefore + 1);

      GATEWAY.clearOverdueDebt(customer);
      Map<String, Object> afterPaying = verification(account.getId(), customer);
      afterPaying.put("requireNoOverdueDebt", true);

      assertThat(answerTo(afterPaying).type()).isEqualTo("ACCOUNT_VERIFIED");
    }

    @Test
    void isNotAnsweredWhileCustomerServiceOrCreditServiceCannotBeReached() {
      UUID customer = personalCustomer();
      AccountResponse account = openSavings(customer, "0");
      UUID withoutCustomers = UUID.randomUUID();
      UUID withoutCredits = UUID.randomUUID();
      Map<String, Object> asking = verification(withoutCredits, account.getId(), customer);
      asking.put("requireNoOverdueDebt", true);
      // The three attempts of the first handling fail; the second handling gets the answer.
      GATEWAY.failTimes(StubGateway.CUSTOMERS, 503, 3);

      List<ILoggingEvent> customersLog =
          logged(
              () -> answerTo(verification(withoutCustomers, account.getId(), customer)),
              Level.WARN,
              "could not be handled",
              1);

      GATEWAY.failTimes(StubGateway.CREDITS, 503, 3);
      List<ILoggingEvent> creditsLog =
          logged(() -> answerTo(asking), Level.WARN, "could not be handled", 1);

      assertThat(kafka().awaitReplies(withoutCustomers, 1))
          .singleElement()
          .satisfies(reply -> assertThat(reply.type()).isEqualTo("ACCOUNT_VERIFIED"));
      assertThat(kafka().awaitReplies(withoutCredits, 1))
          .singleElement()
          .satisfies(reply -> assertThat(reply.type()).isEqualTo("ACCOUNT_VERIFIED"));
      assertThat(customersLog)
          .hasSize(1)
          .allSatisfy(
              event ->
                  assertThat(event.getFormattedMessage())
                      .startsWith("VERIFY_ACCOUNT could not be handled")
                      .contains("DependencyUnavailableException"));
      assertThat(creditsLog)
          .hasSize(1)
          .allSatisfy(
              event ->
                  assertThat(event.getFormattedMessage())
                      .contains("DependencyUnavailableException"));
    }

    @Test
    void confirmsEveryHolderButNotAnAuthorizedSigner() {
      UUID company = businessCustomer("STANDARD");
      UUID partner = businessCustomer("STANDARD");
      UUID signer = personalCustomer();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("product", "CHECKING");
      body.put("currency", "PEN");
      body.put("primaryHolderId", company);
      body.put("holderIds", List.of(company, partner));
      body.put("authorizedSignerIds", List.of(signer));
      body.put("initialDeposit", 0);
      AccountResponse account =
          post("/api/v1/accounts", body)
              .expectStatus()
              .isCreated()
              .expectBody(AccountResponse.class)
              .returnResult()
              .getResponseBody();

      assertThat(answerTo(verification(account.getId(), company)).type())
          .isEqualTo("ACCOUNT_VERIFIED");
      assertThat(answerTo(verification(account.getId(), partner)).type())
          .isEqualTo("ACCOUNT_VERIFIED");
      assertRejected(
          answerTo(verification(account.getId(), signer)),
          "ACCOUNT_VERIFICATION_REJECTED",
          "ACCOUNT_NOT_OWNED");
    }

    @Test
    void ofAnAccountOfSomeoneElseUnknownOrClosedIsRejected() {
      UUID customer = personalCustomer();
      AccountResponse account = openSavings(customer, "0");
      AccountResponse closed = open("CHECKING", "PEN", customer, "0");
      close(closed.getId());
      UUID requestId = UUID.randomUUID();

      Reply notOwned = answerTo(verification(requestId, account.getId(), personalCustomer()));

      assertRejected(notOwned, "ACCOUNT_VERIFICATION_REJECTED", "ACCOUNT_NOT_OWNED");
      assertThat(notOwned.key()).isEqualTo(requestId.toString());
      assertThat(notOwned.body().accountId()).isEqualTo(account.getId());
      assertThat(notOwned.json()).doesNotContain("customerId", "currency", "operationId");
      assertRejected(
          answerTo(verification(UUID.randomUUID(), customer)),
          "ACCOUNT_VERIFICATION_REJECTED",
          "ACCOUNT_NOT_FOUND");
      assertRejected(
          answerTo(verification(closed.getId(), customer)),
          "ACCOUNT_VERIFICATION_REJECTED",
          "ACCOUNT_CLOSED");
    }
  }

  @Nested
  class ReplyTo {

    @Test
    void theAnswerGoesToTheTopicTheCommandNames() {
      UUID customer = personalCustomer();
      AccountResponse account = openSavings(customer, "100.00");
      UUID verificationId = UUID.randomUUID();
      UUID debitId = UUID.randomUUID();
      Map<String, Object> verification = verification(verificationId, account.getId(), customer);
      verification.put("replyTo", CARD_REPLIES_TOPIC);
      Map<String, Object> debit = debit(debitId, UUID.randomUUID(), account.getId(), "40.00");
      debit.put("replyTo", CARD_REPLIES_TOPIC);

      kafka().send(verification, CORRELATION);
      kafka().send(debit, CORRELATION);

      Reply verified = cardKafka().awaitReply(verificationId);
      Reply debited = cardKafka().awaitReply(debitId);
      assertThat(verified.type()).isEqualTo("ACCOUNT_VERIFIED");
      assertThat(verified.key()).isEqualTo(verificationId.toString());
      assertThat(verified.correlationId()).isEqualTo(CORRELATION);
      assertThat(debited.type()).isEqualTo("ACCOUNT_DEBITED");
      assertThat(kafka().repliesWithin(verificationId, Duration.ofMillis(300))).isEmpty();
      assertThat(kafka().repliesWithin(debitId, Duration.ofMillis(300))).isEmpty();
    }

    @Test
    void aRejectionGoesToTheSameTopic() {
      UUID requestId = UUID.randomUUID();
      Map<String, Object> command = verification(requestId, UUID.randomUUID(), UUID.randomUUID());
      command.put("replyTo", CARD_REPLIES_TOPIC);

      kafka().send(command, CORRELATION);

      assertRejected(
          cardKafka().awaitReply(requestId), "ACCOUNT_VERIFICATION_REJECTED", "ACCOUNT_NOT_FOUND");
    }

    @Test
    void namingTheTopicOfTransactionServiceIsTheSameAsNamingNone() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      Map<String, Object> command = credit(account.getId(), "40.00");
      command.put("replyTo", REPLIES_TOPIC);

      assertThat(answerTo(command).type()).isEqualTo("ACCOUNT_CREDITED");
    }

    @Test
    void aCommandThatNamesATopicThatIsNotAllowedIsSkipped() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID skipped = UUID.randomUUID();
      Map<String, Object> elsewhere = debit(skipped, UUID.randomUUID(), account.getId(), "40.00");
      elsewhere.put("replyTo", "banking.account.commands");
      Map<String, Object> blank = debit(skipped, UUID.randomUUID(), account.getId(), "40.00");
      blank.put("replyTo", "");

      List<ILoggingEvent> log =
          logged(
              () -> {
                kafka().send(elsewhere, CORRELATION);
                kafka().send(blank, CORRELATION);
                // Same key, so the same partition: answered after the other two were read.
                return answerTo(debit(account.getId(), "10.00"));
              },
              Level.WARN,
              "Skipping a command",
              2);

      assertThat(log)
          .hasSize(2)
          .allSatisfy(
              event ->
                  assertThat(event.getFormattedMessage())
                      .contains("a topic that is not allowed")
                      .doesNotContain(skipped.toString()));
      assertThat(kafka().repliesWithin(skipped, Duration.ofMillis(300))).isEmpty();
      assertThat(cardKafka().repliesWithin(skipped, Duration.ofMillis(300))).isEmpty();
      assertMoney(storedBalance(account.getId()), "90.00");
    }
  }

  @Nested
  class Failures {

    @Test
    void aFailureThatPassesIsHandledAgainAndAnswered() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      int callsBefore = GATEWAY.calls(StubGateway.PRODUCTS);
      // The three attempts of the first handling fail; the second handling finds the catalog.
      GATEWAY.failTimes(StubGateway.PRODUCTS, 503, 3);

      List<ILoggingEvent> log =
          logged(
              () -> answerTo(debit(account.getId(), "40.00")),
              Level.WARN,
              "could not be handled",
              1);

      assertThat(GATEWAY.calls(StubGateway.PRODUCTS) - callsBefore).isEqualTo(4);
      assertThat(movementCount(account.getId())).isEqualTo(2);
      assertMoney(storedBalance(account.getId()), "60.00");
      // Logged from the thread that got the answer of Product Service: the identifier reached it
      // through the Reactor Context.
      assertThat(log)
          .hasSize(1)
          .allSatisfy(
              event -> {
                assertThat(event.getFormattedMessage()).contains("DependencyUnavailableException");
                assertThat(event.getMDCPropertyMap()).containsEntry("corrId", CORRELATION);
              });
    }

    @Test
    void aCommandThatKeepsFailingIsSkippedAndAnsweredWhenItIsSentAgain() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      // Opening used the catalog: start counting failures from here.
      breakers.getCircuitBreakerRegistry().getAllCircuitBreakers().forEach(CircuitBreaker::reset);
      int callsBefore = GATEWAY.calls(StubGateway.PRODUCTS);
      UUID transactionId = UUID.randomUUID();
      Map<String, Object> command =
          debit(transactionId, UUID.randomUUID(), account.getId(), "40.00");
      GATEWAY.fail(StubGateway.PRODUCTS, 503);

      kafka().send(command, CORRELATION);
      // Handled four times, the first one and three retries, with three attempts each.
      await()
          .atMost(Duration.ofSeconds(30))
          .until(() -> GATEWAY.calls(StubGateway.PRODUCTS) - callsBefore == 12);

      assertThat(kafka().repliesWithin(transactionId, Duration.ofSeconds(1))).isEmpty();
      assertThat(GATEWAY.calls(StubGateway.PRODUCTS) - callsBefore).isEqualTo(12);
      assertThat(movementCount(account.getId())).isEqualTo(1);

      GATEWAY.recover(StubGateway.PRODUCTS);
      kafka().send(command, CORRELATION);

      assertThat(kafka().awaitReply(transactionId).type()).isEqualTo("ACCOUNT_DEBITED");
      assertMoney(storedBalance(account.getId()), "60.00");
    }

    @Test
    void messagesThatAreNotCommandsAreSkipped() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      String key = account.getId().toString();
      UUID unknownType = UUID.randomUUID();
      UUID incomplete = UUID.randomUUID();
      Map<String, Object> noAmount = debit(incomplete, UUID.randomUUID(), account.getId(), "1.00");
      noAmount.remove("amount");
      Map<String, Object> noOriginal =
          reversal(incomplete, UUID.randomUUID(), UUID.randomUUID(), account.getId());
      noOriginal.remove("originalOperationId");
      Map<String, Object> noOperation = debit(incomplete, null, account.getId(), "1.00");
      Map<String, Object> closeAccount =
          debit(unknownType, UUID.randomUUID(), account.getId(), "1");
      closeAccount.put("type", "CLOSE_ACCOUNT");
      Map<String, Object> noCurrency = credit(incomplete, UUID.randomUUID(), account.getId(), "1");
      noCurrency.remove("currency");
      Map<String, Object> noCustomer = verification(incomplete, account.getId(), null);
      Map<String, Object> noAccount = verification(incomplete, null, UUID.randomUUID());
      UUID transactionId = UUID.randomUUID();

      List<ILoggingEvent> log =
          logged(
              () -> {
                kafka().sendRaw(key, "not json", CORRELATION);
                kafka().sendRaw(key, "[1, 2]", CORRELATION);
                kafka().sendRaw(key, "null", CORRELATION);
                kafka().sendRaw(key, null, CORRELATION);
                kafka().send(closeAccount, CORRELATION);
                kafka().send(noAmount, CORRELATION);
                kafka().send(noOriginal, CORRELATION);
                kafka().send(noOperation, CORRELATION);
                kafka().send(noCurrency, CORRELATION);
                kafka().send(noCustomer, CORRELATION);
                kafka().sendRaw(key, json(noAccount), CORRELATION);
                // Same key, so the same partition: answered after all the others were read.
                return answerTo(debit(transactionId, UUID.randomUUID(), account.getId(), "40.00"));
              },
              Level.WARN,
              "Skipping a message",
              11);

      assertThat(log)
          .hasSize(11)
          .allSatisfy(
              event ->
                  assertThat(event.getFormattedMessage())
                      .startsWith("Skipping a message that is not a command")
                      .doesNotContain("not json", unknownType.toString()));
      assertThat(kafka().repliesWithin(unknownType, Duration.ofMillis(300))).isEmpty();
      assertThat(kafka().repliesWithin(incomplete, Duration.ofMillis(300))).isEmpty();
      assertThat(movementCount(account.getId())).isEqualTo(2);
    }
  }

  @Nested
  class Correlation {

    @Test
    void theAnswerAndTheLogCarryTheIdentifierOfTheCommand() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID transactionId = UUID.randomUUID();
      Reply[] reply = new Reply[1];

      List<ILoggingEvent> log =
          logged(
              () ->
                  reply[0] =
                      answerTo(debit(transactionId, UUID.randomUUID(), account.getId(), "40.00")),
              Level.INFO,
              transactionId.toString(),
              1);

      assertThat(reply[0].correlationId()).isEqualTo(CORRELATION);
      assertThat(GATEWAY.correlationIds(StubGateway.PRODUCTS)).endsWith(CORRELATION);
      assertThat(log)
          .hasSize(1)
          .allSatisfy(
              event -> {
                assertThat(event.getFormattedMessage())
                    .startsWith("DEBIT_ACCOUNT -> ACCOUNT_DEBITED in ")
                    .contains("transactionId=" + transactionId);
                assertThat(event.getMDCPropertyMap()).containsEntry("corrId", CORRELATION);
              });
    }

    @Test
    void aCommandWithoutAUsableIdentifierGetsANewOne() {
      AccountResponse account = openSavings(personalCustomer(), "100.00");
      UUID none = UUID.randomUUID();
      UUID unusable = UUID.randomUUID();

      kafka().send(debit(none, UUID.randomUUID(), account.getId(), "10.00"), null);
      kafka().send(debit(unusable, UUID.randomUUID(), account.getId(), "10.00"), "two words");

      String first = kafka().awaitReply(none).correlationId();
      String second = kafka().awaitReply(unusable).correlationId();
      assertThat(UUID.fromString(first)).isNotEqualTo(UUID.fromString(second));
    }
  }

  // ----- commands

  private static Map<String, Object> debit(UUID accountId, String amount) {
    return debit(UUID.randomUUID(), UUID.randomUUID(), accountId, amount);
  }

  private static Map<String, Object> debit(
      UUID transactionId, UUID operationId, UUID accountId, String amount) {
    Map<String, Object> command = new LinkedHashMap<>();
    command.put("type", "DEBIT_ACCOUNT");
    command.put("transactionId", transactionId);
    command.put("operationId", operationId);
    command.put("accountId", accountId);
    command.put("amount", new BigDecimal(amount));
    command.put("currency", "PEN");
    // Transaction Service may add fields later; the service ignores the ones it does not know.
    command.put("creditId", UUID.randomUUID());
    return command;
  }

  private static Map<String, Object> credit(UUID accountId, String amount) {
    return credit(UUID.randomUUID(), UUID.randomUUID(), accountId, amount);
  }

  private static Map<String, Object> credit(
      UUID transactionId, UUID operationId, UUID accountId, String amount) {
    Map<String, Object> command = debit(transactionId, operationId, accountId, amount);
    command.put("type", "CREDIT_ACCOUNT");
    return command;
  }

  private static Map<String, Object> verification(UUID accountId, UUID customerId) {
    return verification(UUID.randomUUID(), accountId, customerId);
  }

  private static Map<String, Object> verification(
      UUID transactionId, UUID accountId, UUID customerId) {
    Map<String, Object> command = new LinkedHashMap<>();
    command.put("type", "VERIFY_ACCOUNT");
    command.put("transactionId", transactionId);
    command.put("accountId", accountId);
    command.put("customerId", customerId);
    return command;
  }

  private static String json(Map<String, Object> command) {
    return JsonMapper.builder().build().writeValueAsString(command);
  }

  private static Map<String, Object> reversal(
      UUID transactionId, UUID operationId, UUID originalOperationId, UUID accountId) {
    Map<String, Object> command = new LinkedHashMap<>();
    command.put("type", "REVERSE_DEBIT");
    command.put("transactionId", transactionId);
    command.put("operationId", operationId);
    command.put("originalOperationId", originalOperationId);
    command.put("accountId", accountId);
    return command;
  }

  /** Sends the command and waits for the answer of its transaction. */
  private static Reply answerTo(Map<String, Object> command) {
    kafka().send(command, CORRELATION);
    return kafka().awaitReply((UUID) command.get("transactionId"));
  }

  private static void assertRejected(Reply reply, String type, String code) {
    assertThat(reply.type()).isEqualTo(type);
    assertThat(reply.code()).isEqualTo(code);
    assertThat(reply.body().message()).isNotBlank();
  }

  // ----- accounts

  /** Five deposits of 10.00: the next movement of a savings account pays the fee of 2.50. */
  private void useTheFreeQuota(UUID accountId) {
    for (int i = 0; i < 5; i++) {
      deposit(accountId, "10.00");
    }
  }

  private void close(UUID accountId) {
    String etag =
        webTestClient
            .get()
            .uri("/api/v1/accounts/{id}", accountId)
            .exchange()
            .returnResult(Void.class)
            .getResponseHeaders()
            .getETag();
    webTestClient
        .delete()
        .uri("/api/v1/accounts/{id}", accountId)
        .header("If-Match", etag)
        .exchange()
        .expectStatus()
        .is2xxSuccessful();
  }

  // ----- log of the listener

  /**
   * Runs the action and returns the lines the listener logged at the given level with the marker in
   * their message. The listener logs the outcome right after the answer is out, so this waits until
   * the expected number of lines is there.
   */
  private static List<ILoggingEvent> logged(
      Supplier<?> action, Level level, String marker, int expected) {
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    Logger logger = (Logger) LoggerFactory.getLogger(LISTENER_LOGGER);
    logger.addAppender(appender);
    Supplier<List<ILoggingEvent>> lines =
        () ->
            List.copyOf(appender.list).stream()
                .filter(event -> event.getLevel() == level)
                .filter(event -> event.getFormattedMessage().contains(marker))
                .toList();
    try {
      action.get();
      await().atMost(Duration.ofSeconds(10)).until(() -> lines.get().size() >= expected);
    } finally {
      logger.detachAppender(appender);
    }
    return lines.get();
  }
}
