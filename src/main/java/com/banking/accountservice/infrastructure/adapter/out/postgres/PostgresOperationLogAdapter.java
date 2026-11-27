package com.banking.accountservice.infrastructure.adapter.out.postgres;

import static org.springframework.data.relational.core.query.Criteria.where;
import static org.springframework.data.relational.core.query.Query.query;

import com.banking.accountservice.application.exception.OperationAlreadyRecordedException;
import com.banking.accountservice.application.exception.OperationAlreadyReversedException;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.out.OperationLogPort;
import java.util.UUID;
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate;
import org.springframework.data.relational.core.query.Update;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Operation log on PostgreSQL. The primary key of {@code operations} is the idempotency key: a
 * second INSERT of the same key blocks until the first transaction ends and fails with a unique
 * violation if it committed. A unique index on the reversed operation does the same for two
 * reversals of one withdrawal.
 */
@Component
public class PostgresOperationLogAdapter implements OperationLogPort {

  static final String PRIMARY_KEY = "pk_operations";
  static final String REVERSED_OPERATION = "uk_operations_reversed_operation";
  private static final String STATUS = "status";

  private final R2dbcEntityTemplate template;

  public PostgresOperationLogAdapter(R2dbcEntityTemplate template) {
    this.template = template;
  }

  @Override
  public Mono<RecordedOperation> findById(UUID operationId) {
    return template
        .selectOne(
            query(where("id").is(operationId).and(STATUS).is(OperationRow.COMPLETED)),
            OperationRow.class)
        .map(OperationRow::toRecorded);
  }

  @Override
  public Mono<Void> claim(OperationRequest request) {
    return template
        .insert(OperationRow.claimed(request))
        .then()
        .onErrorMap(
            error -> PostgresErrors.isUniqueViolation(error, PRIMARY_KEY),
            error -> new OperationAlreadyRecordedException(request.operationId(), error))
        .onErrorMap(
            error -> PostgresErrors.isUniqueViolation(error, REVERSED_OPERATION),
            error -> new OperationAlreadyReversedException(request.reversedOperationId(), error));
  }

  @Override
  public Mono<Void> complete(RecordedOperation operation) {
    Update update =
        Update.update(STATUS, OperationRow.COMPLETED)
            .set("currency", operation.currency().name())
            .set("fee", operation.fee())
            .set("balanceAfter", operation.balanceAfter())
            .set("occurredAt", operation.occurredAt())
            .set("businessDate", operation.businessDate());
    if (operation.transferKind() != null) {
      update = update.set("transferKind", operation.transferKind().name());
    }
    return template
        .update(OperationRow.class)
        .matching(
            query(where("id").is(operation.operationId()).and(STATUS).is(OperationRow.PROCESSING)))
        .apply(update)
        .flatMap(
            rows ->
                rows == 1
                    ? Mono.<Void>empty()
                    : Mono.error(
                        new IllegalStateException(
                            "Operation "
                                + operation.operationId()
                                + " was not claimed by this transaction.")));
  }
}
