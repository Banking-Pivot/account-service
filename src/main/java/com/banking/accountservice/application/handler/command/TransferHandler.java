package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.command.TransferCommand;
import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.model.OperationOutcome;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.OperationResult;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.in.TransferUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.port.out.AccountWritePort;
import com.banking.accountservice.application.port.out.MovementWritePort;
import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.application.support.BusinessCalendar;
import com.banking.accountservice.domain.exception.AccountClosedException;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.Movement;
import com.banking.accountservice.domain.model.enums.OperationType;
import com.banking.accountservice.domain.model.enums.TransferKind;
import com.banking.accountservice.domain.model.vo.PostingContext;
import com.banking.accountservice.domain.model.vo.ProductPolicy;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Transfer between two accounts of the bank, idempotent by operationId.
 *
 * <p>Before the transaction, the terms of both products are read from Product Service without
 * locking anything. An account that does not exist simply has no terms yet: the checks below report
 * it.
 *
 * <p>Inside the transaction of {@link IdempotentOperationExecutor}:
 *
 * <ol>
 *   <li>Locks both rows one after the other in ascending ID order. Two transfers in opposite
 *       directions lock in the same order, so they queue instead of deadlocking.
 *   <li>Under the locks checks: source exists (404) and is active (409), destination exists and is
 *       active, same currency (422).
 *   <li>Debits the source under its product terms and credits the destination under its own: each
 *       side checks its limit, fixed-term day and fee.
 *   <li>Writes the source, its movement, the destination and its movement. A failure at any point
 *       rolls back everything, including the claim of the key.
 * </ol>
 */
public class TransferHandler implements TransferUseCase {

  private static final Comparator<UUID> LOCK_ORDER = Comparator.comparing(UUID::toString);

  private final IdempotentOperationExecutor executor;
  private final AccountReadPort accountReader;
  private final AccountWritePort accounts;
  private final MovementWritePort movements;
  private final ProductCatalogPort catalog;
  private final BusinessCalendar calendar;

  /**
   * Creates the handler with the executor that makes the transfer idempotent, the unlocked account
   * reader and the product catalog used for the terms, the write ports used under the locks and the
   * business calendar.
   */
  public TransferHandler(
      IdempotentOperationExecutor executor,
      AccountReadPort accountReader,
      AccountWritePort accounts,
      MovementWritePort movements,
      ProductCatalogPort catalog,
      BusinessCalendar calendar) {
    this.executor = Objects.requireNonNull(executor);
    this.accountReader = Objects.requireNonNull(accountReader);
    this.accounts = Objects.requireNonNull(accounts);
    this.movements = Objects.requireNonNull(movements);
    this.catalog = Objects.requireNonNull(catalog);
    this.calendar = Objects.requireNonNull(calendar);
  }

  @Override
  public Mono<OperationResult> execute(TransferCommand command) {
    return Mono.fromCallable(() -> toRequest(command))
        .flatMap(
            request ->
                executor.execute(
                    request, () -> termsByAccount(request), terms -> lockAndPost(request, terms)));
  }

  private static OperationRequest toRequest(TransferCommand command) {
    if (command.sourceAccountId().equals(command.destinationAccountId())) {
      throw new AccountRuleViolationException(
          RuleViolation.SAME_ACCOUNT_TRANSFER,
          "The destination account must be different from the source account.");
    }
    return new OperationRequest(
        command.operationId(),
        OperationType.TRANSFER,
        command.sourceAccountId(),
        command.destinationAccountId(),
        command.amount(),
        command.description());
  }

  /** Terms of the product of each account that exists, by account ID. Holds no lock. */
  private Mono<Map<UUID, ProductPolicy>> termsByAccount(OperationRequest request) {
    return Flux.just(request.accountId(), request.counterpartyAccountId())
        .concatMap(accountReader::findById)
        .concatMap(
            account ->
                catalog
                    .find(account.product())
                    .map(product -> Map.entry(account.id(), product.policyFor(account.currency()))))
        .collectMap(Map.Entry::getKey, Map.Entry::getValue);
  }

  private Mono<RecordedOperation> lockAndPost(
      OperationRequest request, Map<UUID, ProductPolicy> terms) {
    UUID sourceId = request.accountId();
    UUID destinationId = request.counterpartyAccountId();
    return Flux.fromIterable(lockOrder(sourceId, destinationId))
        .concatMap(accounts::lockById)
        .collectMap(Account::getId)
        .flatMap(locked -> post(request, locked.get(sourceId), locked.get(destinationId), terms));
  }

  /** Ascending order of the canonical text form, the same order PostgreSQL uses for UUIDs. */
  static List<UUID> lockOrder(UUID first, UUID second) {
    return Stream.of(first, second).sorted(LOCK_ORDER).toList();
  }

  private Mono<RecordedOperation> post(
      OperationRequest request,
      Account source,
      Account destination,
      Map<UUID, ProductPolicy> terms) {
    requireTransferable(request, source, destination);
    long sourceVersion = source.getVersion();
    long destinationVersion = destination.getVersion();
    PostingContext context = calendar.posting(request.operationId(), request.description());

    Movement debit =
        source.transferOut(request.amount(), destination.getId(), termsOf(source, terms), context);
    Movement credit =
        credit(destination, request, source.getId(), termsOf(destination, terms), context);
    TransferKind kind =
        source.primaryHolderId().equals(destination.primaryHolderId())
            ? TransferKind.OWN_ACCOUNTS
            : TransferKind.THIRD_PARTY;

    RecordedOperation recorded =
        RecordedOperation.of(
            request, context, OperationOutcome.of(source.getCurrency(), kind, debit));
    return accounts
        .update(source, sourceVersion)
        .then(movements.append(debit))
        .then(accounts.update(destination, destinationVersion))
        .then(movements.append(credit))
        .thenReturn(recorded);
  }

  private static void requireTransferable(
      OperationRequest request, Account source, Account destination) {
    if (source == null) {
      throw new AccountNotFoundException(request.accountId());
    }
    if (!source.isActive()) {
      throw new AccountClosedException(source.getId());
    }
    if (destination == null) {
      throw new AccountRuleViolationException(
          RuleViolation.DESTINATION_ACCOUNT_NOT_FOUND,
          "Destination account " + request.counterpartyAccountId() + " was not found.");
    }
    if (!destination.isActive()) {
      throw new AccountRuleViolationException(
          RuleViolation.DESTINATION_ACCOUNT_CLOSED,
          "Destination account " + destination.getId() + " is closed.");
    }
    if (source.getCurrency() != destination.getCurrency()) {
      throw new AccountRuleViolationException(
          RuleViolation.CURRENCY_MISMATCH, "Both accounts must use the same currency.");
    }
  }

  /**
   * Terms read before the transaction. An account is visible to that read from the moment its
   * opening commits, which is before any client knows its ID, so a locked account always has them.
   */
  private static ProductPolicy termsOf(Account account, Map<UUID, ProductPolicy> terms) {
    ProductPolicy policy = terms.get(account.getId());
    if (policy == null) {
      throw new IllegalStateException(
          "No product terms were read for account " + account.getId() + ".");
    }
    return policy;
  }

  /** Credits the destination; a rule it breaks is reported as the destination's. */
  private static Movement credit(
      Account destination,
      OperationRequest request,
      UUID sourceId,
      ProductPolicy policy,
      PostingContext context) {
    try {
      return destination.transferIn(request.amount(), sourceId, policy, context);
    } catch (AccountRuleViolationException rejected) {
      throw new AccountRuleViolationException(
          rejected.violation(), "Destination account: " + rejected.getMessage());
    }
  }
}
