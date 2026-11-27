package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.Movement;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.enums.TransferKind;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Result of an operation for the account in the request path, stored with the operation.
 *
 * @param transferKind {@code null} unless the operation is a transfer
 */
public record OperationOutcome(
    CurrencyCode currency, TransferKind transferKind, BigDecimal fee, BigDecimal balanceAfter) {

  /** Requires the currency, the fee and the balance after the operation. */
  public OperationOutcome {
    Objects.requireNonNull(currency, "currency");
    Objects.requireNonNull(fee, "fee");
    Objects.requireNonNull(balanceAfter, "balanceAfter");
  }

  /** Outcome taken from the movement of the account in the path. */
  public static OperationOutcome of(
      CurrencyCode currency, TransferKind transferKind, Movement movement) {
    return new OperationOutcome(currency, transferKind, movement.fee(), movement.balanceAfter());
  }
}
