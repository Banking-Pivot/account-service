package com.banking.accountservice.application.command;

import com.banking.accountservice.domain.model.enums.CurrencyCode;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Withdrawal request identified by the client's idempotency key.
 *
 * @param expectedCurrency currency the account must operate in, {@code null} to accept any
 */
public record WithdrawCommand(
    UUID operationId,
    UUID accountId,
    BigDecimal amount,
    String description,
    CurrencyCode expectedCurrency) {

  /** Requires the operationId and the account. */
  public WithdrawCommand {
    Objects.requireNonNull(operationId, "operationId");
    Objects.requireNonNull(accountId, "accountId");
  }

  /** A withdrawal in whatever currency the account operates in. */
  public WithdrawCommand(UUID operationId, UUID accountId, BigDecimal amount, String description) {
    this(operationId, accountId, amount, description, null);
  }
}
