package com.banking.accountservice.application.query;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks whether a customer can be given a product that uses one of its accounts.
 *
 * @param requireNoOverdueDebt whether debt past its due date in a credit product refuses the
 *     customer
 */
public record VerifyCustomerQuery(UUID customerId, boolean requireNoOverdueDebt) {

  /** Requires the ID of the customer. */
  public VerifyCustomerQuery {
    Objects.requireNonNull(customerId, "customerId");
  }
}
