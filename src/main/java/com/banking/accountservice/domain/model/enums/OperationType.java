package com.banking.accountservice.domain.model.enums;

/**
 * Monetary operation recorded under an operation ID. OPENING_DEPOSIT is created by the service;
 * REVERSAL is requested by Transaction Service when a payment made from the account fails.
 */
public enum OperationType {
  OPENING_DEPOSIT,
  DEPOSIT,
  WITHDRAWAL,
  TRANSFER,
  REVERSAL
}
