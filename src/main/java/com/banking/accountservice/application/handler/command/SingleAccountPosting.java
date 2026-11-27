package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.model.OperationOutcome;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.port.out.AccountWritePort;
import com.banking.accountservice.application.port.out.MovementWritePort;
import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.application.support.BusinessCalendar;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.Movement;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.vo.PostingContext;
import com.banking.accountservice.domain.model.vo.ProductPolicy;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import reactor.core.publisher.Mono;

/**
 * Deposit or withdrawal on one account, in the two steps of {@link IdempotentOperationExecutor}.
 *
 * <p>Before the transaction, {@link #termsOf} reads the account without locking it and asks Product
 * Service for the terms of its product. The product and the currency of an account never change, so
 * those terms still apply once the row is locked.
 *
 * <p>Inside the transaction, {@link #post} locks the row, applies the operation with those terms,
 * stores balance and counters conditioned on the locked revision and appends the movement. The
 * posting instant is taken after the lock, so the history of an account is in time order even when
 * requests wait for each other.
 */
public class SingleAccountPosting {

  private final AccountReadPort accountReader;
  private final AccountWritePort accounts;
  private final MovementWritePort movements;
  private final ProductCatalogPort catalog;
  private final BusinessCalendar calendar;

  /**
   * Creates the posting with the unlocked account reader and the product catalog used for the
   * terms, the write ports used under the lock and the business calendar.
   */
  public SingleAccountPosting(
      AccountReadPort accountReader,
      AccountWritePort accounts,
      MovementWritePort movements,
      ProductCatalogPort catalog,
      BusinessCalendar calendar) {
    this.accountReader = Objects.requireNonNull(accountReader);
    this.accounts = Objects.requireNonNull(accounts);
    this.movements = Objects.requireNonNull(movements);
    this.catalog = Objects.requireNonNull(catalog);
    this.calendar = Objects.requireNonNull(calendar);
  }

  /** Terms of the product of the account, in its currency. Holds no lock. */
  public Mono<ProductPolicy> termsOf(UUID accountId) {
    return termsOf(accountId, null);
  }

  /**
   * Terms of the product of the account, in its currency. Holds no lock.
   *
   * @param expectedCurrency currency the caller wants to operate in; when it is not the currency of
   *     the account the operation is rejected here, before anything is written. {@code null}
   *     accepts any
   */
  public Mono<ProductPolicy> termsOf(UUID accountId, CurrencyCode expectedCurrency) {
    return accountReader
        .findById(accountId)
        .switchIfEmpty(Mono.error(() -> new AccountNotFoundException(accountId)))
        .doOnNext(account -> requireCurrency(account.currency(), expectedCurrency))
        .flatMap(
            account ->
                catalog
                    .find(account.product())
                    .map(product -> product.policyFor(account.currency())));
  }

  /**
   * Locks the account, applies the operation under the given terms and writes the balance, the
   * counters and the movement. Runs inside the transaction that claimed the operationId.
   *
   * @param policy terms read by {@link #termsOf} before the transaction
   * @return the record of the operation, to be stored with its key
   */
  public Mono<RecordedOperation> post(
      OperationRequest request, ProductPolicy policy, Posting posting) {
    return write(
        request, (account, context) -> posting.apply(account, request.amount(), policy, context));
  }

  /**
   * Locks the account and returns to it the amount and the fee of the withdrawal the request
   * reverses. Needs no product terms: a reversal is free and outside the monthly quota. Runs inside
   * the transaction that claimed the operationId.
   *
   * @param withdrawal the recorded withdrawal being reversed
   * @return the record of the reversal, to be stored with its key
   */
  public Mono<RecordedOperation> reverse(OperationRequest request, RecordedOperation withdrawal) {
    return write(
        request,
        (account, context) ->
            account.reverseWithdrawal(withdrawal.amount(), withdrawal.fee(), context));
  }

  private Mono<RecordedOperation> write(
      OperationRequest request, BiFunction<Account, PostingContext, Movement> operation) {
    return accounts
        .lockById(request.accountId())
        .switchIfEmpty(Mono.error(() -> new AccountNotFoundException(request.accountId())))
        .flatMap(
            account -> {
              long lockedVersion = account.getVersion();
              PostingContext context =
                  calendar.posting(request.operationId(), request.description());
              Movement movement = operation.apply(account, context);
              RecordedOperation recorded =
                  RecordedOperation.of(
                      request, context, OperationOutcome.of(account.getCurrency(), null, movement));
              return accounts
                  .update(account, lockedVersion)
                  .then(movements.append(movement))
                  .thenReturn(recorded);
            });
  }

  private static void requireCurrency(CurrencyCode actual, CurrencyCode expected) {
    if (expected != null && expected != actual) {
      throw new AccountRuleViolationException(
          RuleViolation.CURRENCY_MISMATCH, "The account operates in " + actual + ".");
    }
  }

  /** A monetary operation of the aggregate, such as {@code Account::deposit}. */
  @FunctionalInterface
  public interface Posting {

    Movement apply(
        Account account, BigDecimal amount, ProductPolicy policy, PostingContext context);
  }
}
