package com.banking.accountservice.domain.model.enums;

/** Lifecycle of an account. Closing is logical: the record and its history remain. */
public enum AccountStatus {
  ACTIVE,
  CLOSED
}
