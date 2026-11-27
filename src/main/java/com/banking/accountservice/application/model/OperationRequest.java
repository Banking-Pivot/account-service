package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.Amounts;
import com.banking.accountservice.domain.model.enums.OperationType;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * The data an operationId stands for. A repeated request is recognized only when every field
 * matches the recorded operation.
 *
 * @param accountId account in the request path
 * @param counterpartyAccountId transfer destination, {@code null} otherwise
 * @param description stripped; blank becomes {@code null}
 * @param reversedOperationId withdrawal a reversal undoes, {@code null} otherwise
 */
public record OperationRequest(
    UUID operationId,
    OperationType type,
    UUID accountId,
    UUID counterpartyAccountId,
    BigDecimal amount,
    String description,
    UUID reversedOperationId) {

  /** A deposit, withdrawal or transfer: an operation that reverses no other. */
  public OperationRequest(
      UUID operationId,
      OperationType type,
      UUID accountId,
      UUID counterpartyAccountId,
      BigDecimal amount,
      String description) {
    this(operationId, type, accountId, counterpartyAccountId, amount, description, null);
  }

  /**
   * Requires the operationId, the type and the account, validates the amount as positive with two
   * decimals and strips the description.
   */
  public OperationRequest {
    Objects.requireNonNull(operationId, "operationId");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(accountId, "accountId");
    amount = Amounts.positive(amount);
    description = description == null || description.isBlank() ? null : description.strip();
  }

  /** Whether the recorded operation was created by exactly this request. */
  public boolean matches(RecordedOperation recorded) {
    return type == recorded.type()
        && accountId.equals(recorded.accountId())
        && Objects.equals(counterpartyAccountId, recorded.counterpartyAccountId())
        && amount.compareTo(recorded.amount()) == 0
        && Objects.equals(description, recorded.description())
        && Objects.equals(reversedOperationId, recorded.reversedOperationId());
  }
}
