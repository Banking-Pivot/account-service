package com.banking.accountservice.application.command;

import java.util.Objects;
import java.util.UUID;

/**
 * Request to return to an account the amount and the fee of one of its withdrawals.
 *
 * @param operationId idempotency key of the reversal itself
 * @param originalOperationId operationId of the withdrawal to reverse
 * @param accountId account the withdrawal was made from
 */
public record ReverseWithdrawalCommand(
    UUID operationId, UUID originalOperationId, UUID accountId, String description) {

  /** Requires the two operation IDs and the account. */
  public ReverseWithdrawalCommand {
    Objects.requireNonNull(operationId, "operationId");
    Objects.requireNonNull(originalOperationId, "originalOperationId");
    Objects.requireNonNull(accountId, "accountId");
  }
}
