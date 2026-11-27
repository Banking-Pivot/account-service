package com.banking.accountservice.infrastructure.adapter.in.kafka;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * A command another service sends to this one, as it travels in Kafka: one JSON object for the four
 * types, with the fields each type does not use left out.
 *
 * @param type {@link #DEBIT_ACCOUNT}, {@link #REVERSE_DEBIT}, {@link #CREDIT_ACCOUNT} or {@link
 *     #VERIFY_ACCOUNT}
 * @param transactionId transaction or request the command belongs to; the answer carries it back
 * @param operationId idempotency key of the withdrawal, the deposit or the reversal; VERIFY_ACCOUNT
 *     writes nothing and has none
 * @param originalOperationId REVERSE_DEBIT only: operationId of the withdrawal to give back
 * @param customerId VERIFY_ACCOUNT only: customer who must be a holder of the account
 * @param amount DEBIT_ACCOUNT and CREDIT_ACCOUNT: amount to withdraw or to deposit
 * @param currency DEBIT_ACCOUNT and CREDIT_ACCOUNT: currency the account must operate in
 * @param replyTo topic the answer goes to; {@code null} for the topic of Transaction Service
 * @param requireNoOverdueDebt VERIFY_ACCOUNT only, optional: {@code true} also refuses a customer
 *     with overdue debt in a credit product
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record AccountCommand(
    String type,
    UUID transactionId,
    UUID operationId,
    UUID originalOperationId,
    UUID accountId,
    UUID customerId,
    BigDecimal amount,
    String currency,
    String description,
    String replyTo,
    Boolean requireNoOverdueDebt) {

  static final String DEBIT_ACCOUNT = "DEBIT_ACCOUNT";
  static final String REVERSE_DEBIT = "REVERSE_DEBIT";
  static final String CREDIT_ACCOUNT = "CREDIT_ACCOUNT";
  static final String VERIFY_ACCOUNT = "VERIFY_ACCOUNT";

  /** Whether the type is known and every field that type needs is present. */
  boolean isComplete() {
    if (type == null || transactionId == null || accountId == null) {
      return false;
    }
    return switch (type) {
      case DEBIT_ACCOUNT, CREDIT_ACCOUNT ->
          operationId != null && amount != null && currency != null;
      case REVERSE_DEBIT -> operationId != null && originalOperationId != null;
      case VERIFY_ACCOUNT -> customerId != null;
      default -> false;
    };
  }

  /** A withdrawal or a deposit: the two types that carry an amount and its currency. */
  boolean movesAnAmount() {
    return DEBIT_ACCOUNT.equals(type) || CREDIT_ACCOUNT.equals(type);
  }
}
