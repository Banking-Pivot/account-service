package com.banking.accountservice.application.query;

import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.AccountStatus;
import java.util.Objects;
import java.util.UUID;

/**
 * Lists accounts ordered by ID.
 *
 * @param customerId optional; matches any holder of the account
 * @param product optional filter
 * @param status optional filter
 */
public record ListAccountsQuery(
    PageRequest pageRequest, UUID customerId, AccountProduct product, AccountStatus status) {

  public ListAccountsQuery {
    Objects.requireNonNull(pageRequest, "pageRequest");
  }
}
