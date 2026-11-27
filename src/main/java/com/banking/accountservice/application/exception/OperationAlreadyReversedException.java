package com.banking.accountservice.application.exception;

import java.util.UUID;

/** Another operation already reversed the withdrawal: a withdrawal is given back at most once. */
public class OperationAlreadyReversedException extends RuntimeException {

  public OperationAlreadyReversedException(UUID reversedOperationId, Throwable cause) {
    super("Operation " + reversedOperationId + " was already reversed.", cause);
  }
}
