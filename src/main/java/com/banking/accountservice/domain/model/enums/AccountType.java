package com.banking.accountservice.domain.model.enums;

/**
 * Account family. Personal customers can hold one ACTIVE savings and one ACTIVE checking account.
 */
public enum AccountType {
  SAVINGS,
  CHECKING,
  FIXED_TERM
}
