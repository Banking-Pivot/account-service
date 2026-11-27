package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.exception.OperationAlreadyRecordedException;
import com.banking.accountservice.application.exception.OperationIdConflictException;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.OperationResult;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.out.OperationLogPort;
import com.banking.accountservice.application.port.out.TransactionPort;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import reactor.core.publisher.Mono;

/**
 * Runs a monetary operation at most once per operationId.
 *
 * <ol>
 *   <li>A recorded key is answered from the record: same data is a replay, other data a conflict. A
 *       replay needs nothing else, so it works even when Product Service is down.
 *   <li>Otherwise the preparation runs first, outside any transaction: it is where the product
 *       terms are read from Product Service, so a slow answer never holds a lock.
 *   <li>Then one transaction claims the key (INSERT into the unique primary key), runs the posting
 *       and stores the result. Any error rolls back the claim too, so a failed operation leaves the
 *       key free for a retry.
 *   <li>When a concurrent request with the same key commits first, the claim fails after waiting on
 *       the index; this transaction rolls back and the request is answered from the record the
 *       winner left.
 * </ol>
 */
public class IdempotentOperationExecutor {

  private final OperationLogPort operations;
  private final TransactionPort transactions;

  public IdempotentOperationExecutor(OperationLogPort operations, TransactionPort transactions) {
    this.operations = Objects.requireNonNull(operations);
    this.transactions = Objects.requireNonNull(transactions);
  }

  /**
   * Answers a recorded operationId from its record. Otherwise runs the preparation outside any
   * transaction and then one transaction that claims the key, runs the posting and stores the
   * result.
   *
   * @param preparation what the posting needs from outside the database, read before the
   *     transaction starts; it must emit a value
   * @param posting work done after the claim, inside the same transaction: lock the accounts, apply
   *     the domain operation, write balances and movements and return the record of the operation
   */
  public <P> Mono<OperationResult> execute(
      OperationRequest request,
      Supplier<Mono<P>> preparation,
      Function<P, Mono<RecordedOperation>> posting) {
    return operations
        .findById(request.operationId())
        .map(recorded -> replay(request, recorded))
        .switchIfEmpty(
            Mono.defer(
                () ->
                    preparation
                        .get()
                        .flatMap(prepared -> runOnce(request, () -> posting.apply(prepared)))))
        .onErrorResume(
            OperationAlreadyRecordedException.class,
            lostRace ->
                operations
                    .findById(request.operationId())
                    .switchIfEmpty(Mono.error(lostRace))
                    .map(recorded -> replay(request, recorded)));
  }

  private Mono<OperationResult> runOnce(
      OperationRequest request, Supplier<Mono<RecordedOperation>> posting) {
    return transactions.inTransaction(
        () ->
            operations
                .claim(request)
                .then(Mono.defer(posting))
                .flatMap(
                    recorded ->
                        operations
                            .complete(recorded)
                            .thenReturn(new OperationResult(recorded, false))));
  }

  private static OperationResult replay(OperationRequest request, RecordedOperation recorded) {
    if (!request.matches(recorded)) {
      throw new OperationIdConflictException(request.operationId());
    }
    return new OperationResult(recorded, true);
  }
}
