package com.banking.accountservice.infrastructure.adapter.in.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.infrastructure.config.AccountProperties;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which messages are commands, and where their answers may go. */
class AccountCommandTest {

  private static final UUID ID = UUID.randomUUID();
  private static final BigDecimal AMOUNT = BigDecimal.TEN;

  @Test
  void aDebitAndACreditNeedTheOperationTheAmountAndTheCurrency() {
    for (String type : new String[] {"DEBIT_ACCOUNT", "CREDIT_ACCOUNT"}) {
      assertThat(command(type, ID, ID, null, ID, null, AMOUNT, "PEN").isComplete()).isTrue();
      assertThat(command(type, ID, ID, null, ID, null, AMOUNT, "PEN").movesAnAmount()).isTrue();
      assertThat(command(type, ID, null, null, ID, null, AMOUNT, "PEN").isComplete()).isFalse();
      assertThat(command(type, ID, ID, null, ID, null, null, "PEN").isComplete()).isFalse();
      assertThat(command(type, ID, ID, null, ID, null, AMOUNT, null).isComplete()).isFalse();
    }
  }

  @Test
  void aReversalNeedsItsOperationAndTheOneItReverses() {
    assertThat(command("REVERSE_DEBIT", ID, ID, ID, ID, null, null, null).isComplete()).isTrue();
    assertThat(command("REVERSE_DEBIT", ID, ID, ID, ID, null, null, null).movesAnAmount())
        .isFalse();
    assertThat(command("REVERSE_DEBIT", ID, null, ID, ID, null, null, null).isComplete()).isFalse();
    assertThat(command("REVERSE_DEBIT", ID, ID, null, ID, null, null, null).isComplete()).isFalse();
  }

  @Test
  void aVerificationNeedsTheCustomerAndNoOperation() {
    assertThat(command("VERIFY_ACCOUNT", ID, null, null, ID, ID, null, null).isComplete()).isTrue();
    assertThat(command("VERIFY_ACCOUNT", ID, null, null, ID, ID, null, null).movesAnAmount())
        .isFalse();
    assertThat(command("VERIFY_ACCOUNT", ID, null, null, ID, null, null, null).isComplete())
        .isFalse();
  }

  @Test
  void aVerificationMayAskForNoOverdueDebt() {
    JsonMapper json = JsonMapper.builder().build();
    String command =
        "{\"type\":\"VERIFY_ACCOUNT\",\"transactionId\":\"%s\",\"accountId\":\"%s\","
                .formatted(ID, ID)
            + "\"customerId\":\"%s\",\"replyTo\":\"banking.card.replies\"".formatted(ID);

    AccountCommand asking =
        json.readValue(command + ",\"requireNoOverdueDebt\":true}", AccountCommand.class);
    AccountCommand notAsking = json.readValue(command + "}", AccountCommand.class);

    assertThat(asking.isComplete()).isTrue();
    assertThat(asking.requireNoOverdueDebt()).isTrue();
    assertThat(notAsking.isComplete()).isTrue();
    assertThat(notAsking.requireNoOverdueDebt()).isNull();
  }

  @Test
  void everyCommandNeedsAKnownTypeItsTransactionAndItsAccount() {
    assertThat(command(null, ID, ID, ID, ID, ID, AMOUNT, "PEN").isComplete()).isFalse();
    assertThat(command("CLOSE_ACCOUNT", ID, ID, ID, ID, ID, AMOUNT, "PEN").isComplete()).isFalse();
    assertThat(command("DEBIT_ACCOUNT", null, ID, null, ID, null, AMOUNT, "PEN").isComplete())
        .isFalse();
    assertThat(command("VERIFY_ACCOUNT", ID, null, null, null, ID, null, null).isComplete())
        .isFalse();
  }

  @Test
  void anAnswerGoesToTheTopicOfTransactionServiceOrToOneOfTheAllowedOnes() {
    AccountProperties.Messaging messaging =
        new AccountProperties.Messaging(
            "banking.account.commands",
            "banking.transaction.replies",
            Set.of("banking.card.replies"),
            Duration.ofSeconds(1),
            3,
            Duration.ofSeconds(10));

    assertThat(messaging.allowsReplyTo(null)).isTrue();
    assertThat(messaging.allowsReplyTo("banking.transaction.replies")).isTrue();
    assertThat(messaging.allowsReplyTo("banking.card.replies")).isTrue();
    assertThat(messaging.allowsReplyTo("banking.account.commands")).isFalse();
    assertThat(messaging.allowsReplyTo("")).isFalse();
    assertThat(messaging.replyTopicOf(null)).isEqualTo("banking.transaction.replies");
    assertThat(messaging.replyTopicOf("banking.card.replies")).isEqualTo("banking.card.replies");
    assertThat(messaging.allReplyTopics())
        .containsExactly("banking.transaction.replies", "banking.card.replies");
  }

  private static AccountCommand command(
      String type,
      UUID transactionId,
      UUID operationId,
      UUID originalOperationId,
      UUID accountId,
      UUID customerId,
      BigDecimal amount,
      String currency) {
    return new AccountCommand(
        type,
        transactionId,
        operationId,
        originalOperationId,
        accountId,
        customerId,
        amount,
        currency,
        null,
        null,
        null);
  }
}
