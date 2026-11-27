package com.banking.accountservice.infrastructure.adapter.in;

import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.exception.OperationAlreadyReversedException;
import com.banking.accountservice.application.exception.OperationIdConflictException;
import com.banking.accountservice.domain.exception.AccountClosedException;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import java.util.Optional;

/**
 * A request the service understood and refused: the stable code and the message it answers with,
 * the same over REST and over Kafka. Messages never echo free text from the request.
 *
 * @param code stable error code of the contract
 * @param message explanation for the caller
 */
public record BusinessFailure(String code, String message) {

  /** The account does not exist. */
  public static final BusinessFailure ACCOUNT_NOT_FOUND =
      new BusinessFailure("ACCOUNT_NOT_FOUND", "The account does not exist.");

  /** The account is CLOSED and accepts no more changes. */
  public static final BusinessFailure ACCOUNT_CLOSED =
      new BusinessFailure("ACCOUNT_CLOSED", "The account is closed.");

  /** The customer is not one of the holders of the account. */
  public static final BusinessFailure ACCOUNT_NOT_OWNED =
      new BusinessFailure("ACCOUNT_NOT_OWNED", "The customer is not a holder of the account.");

  /** The operationId already identifies an operation with different data. */
  public static final BusinessFailure OPERATION_ID_CONFLICT =
      new BusinessFailure(
          "OPERATION_ID_CONFLICT", "The operationId was already used with different data.");

  /** Another operation already reversed the withdrawal. */
  public static final BusinessFailure OPERATION_ALREADY_REVERSED =
      new BusinessFailure("OPERATION_ALREADY_REVERSED", "The operation was already reversed.");

  /** The request is malformed; the message says what is wrong with it. */
  public static BusinessFailure invalidRequest(String message) {
    return new BusinessFailure("INVALID_REQUEST", message);
  }

  /** A broken business rule: the name of the rule is the code, the message is the domain's. */
  public static BusinessFailure of(AccountRuleViolationException violation) {
    // Domain messages name rules, IDs and configured values only.
    return new BusinessFailure(violation.violation().name(), violation.getMessage());
  }

  /**
   * The refusal behind a failure of a use case.
   *
   * @return empty when the failure is not a refusal but something that did not work, such as the
   *     database or another service
   */
  public static Optional<BusinessFailure> of(Throwable failure) {
    if (failure instanceof AccountRuleViolationException violation) {
      return Optional.of(of(violation));
    }
    if (failure instanceof AccountNotFoundException) {
      return Optional.of(ACCOUNT_NOT_FOUND);
    }
    if (failure instanceof AccountClosedException) {
      return Optional.of(ACCOUNT_CLOSED);
    }
    if (failure instanceof OperationIdConflictException) {
      return Optional.of(OPERATION_ID_CONFLICT);
    }
    if (failure instanceof OperationAlreadyReversedException) {
      return Optional.of(OPERATION_ALREADY_REVERSED);
    }
    return Optional.empty();
  }
}
