package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.CurrencyCode;
import com.banking.accountservice.domain.model.OperationType;
import com.banking.accountservice.domain.model.PostingContext;
import com.banking.accountservice.domain.model.TransferKind;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A completed operation as stored under its operationId: the request data used to recognize repeats
 * and the result returned to the client.
 *
 * @param reversedOperationId withdrawal this operation undid, {@code null} unless it is a reversal
 */
public record RecordedOperation(
    UUID operationId,
    OperationType type,
    UUID accountId,
    UUID counterpartyAccountId,
    BigDecimal amount,
    String description,
    CurrencyCode currency,
    TransferKind transferKind,
    BigDecimal fee,
    BigDecimal balanceAfter,
    Instant occurredAt,
    LocalDate businessDate,
    UUID reversedOperationId) {

  /** The record a new operation leaves once it commits. */
  public static RecordedOperation of(
      OperationRequest request, PostingContext context, OperationOutcome outcome) {
    return new RecordedOperation(
        request.operationId(),
        request.type(),
        request.accountId(),
        request.counterpartyAccountId(),
        request.amount(),
        request.description(),
        outcome.currency(),
        outcome.transferKind(),
        outcome.fee(),
        outcome.balanceAfter(),
        context.occurredAt(),
        context.businessDate(),
        request.reversedOperationId());
  }
}
