package com.banking.accountservice.domain.model.enums;

/**
 * Products this service operates. The name is the product code in the catalog of Product Service,
 * which owns the terms of each one and the customers it accepts.
 */
public enum AccountProduct {
  SAVINGS(AccountType.SAVINGS),
  VIP_SAVINGS(AccountType.SAVINGS),
  CHECKING(AccountType.CHECKING),
  SME_CHECKING(AccountType.CHECKING),
  FIXED_TERM(AccountType.FIXED_TERM);

  private final AccountType type;

  AccountProduct(AccountType type) {
    this.type = type;
  }

  /** Account family of the product. */
  public AccountType type() {
    return type;
  }
}
