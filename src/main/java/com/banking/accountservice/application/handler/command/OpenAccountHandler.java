package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.command.OpenAccountCommand;
import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.model.OperationOutcome;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.RecordedOperation;
import com.banking.accountservice.application.port.in.OpenAccountUseCase;
import com.banking.accountservice.application.port.out.AccountWritePort;
import com.banking.accountservice.application.port.out.MovementWritePort;
import com.banking.accountservice.application.port.out.OperationLogPort;
import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.application.port.out.TransactionPort;
import com.banking.accountservice.application.support.BusinessCalendar;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.Amounts;
import com.banking.accountservice.domain.model.Movement;
import com.banking.accountservice.domain.model.enums.OperationType;
import com.banking.accountservice.domain.model.vo.AccountParticipants;
import com.banking.accountservice.domain.model.vo.CatalogProduct;
import com.banking.accountservice.domain.model.vo.OpenedAccount;
import com.banking.accountservice.domain.model.vo.OpeningEligibility;
import com.banking.accountservice.domain.model.vo.PostingContext;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import reactor.core.publisher.Mono;

/**
 * Opens an account.
 *
 * <p>Order: request shape (participants, amount) without calls, then the product in the catalog of
 * Product Service, which must still offer it, the primary holder in Customer Service, product and
 * participant rules, the other participants, the overdue debt of the primary holder in Credit
 * Service, the credit card when the product needs one, and finally the opening minimum. Only then
 * does a transaction insert the account, its participants and the opening deposit. The partial
 * unique index of PostgreSQL rejects a second active personal savings or checking account even when
 * two openings race.
 */
public class OpenAccountHandler implements OpenAccountUseCase {

  private final AccountWritePort accounts;
  private final MovementWritePort movements;
  private final OperationLogPort operations;
  private final TransactionPort transactions;
  private final ProductCatalogPort catalog;
  private final CustomerEligibilityVerifier eligibility;
  private final BusinessCalendar calendar;

  /**
   * Creates the handler with the ports the opening writes through (accounts, movements, operation
   * log, transaction), the product catalog, the customer checks and the business calendar.
   */
  public OpenAccountHandler(
      AccountWritePort accounts,
      MovementWritePort movements,
      OperationLogPort operations,
      TransactionPort transactions,
      ProductCatalogPort catalog,
      CustomerEligibilityVerifier eligibility,
      BusinessCalendar calendar) {
    this.accounts = Objects.requireNonNull(accounts);
    this.movements = Objects.requireNonNull(movements);
    this.operations = Objects.requireNonNull(operations);
    this.transactions = Objects.requireNonNull(transactions);
    this.catalog = Objects.requireNonNull(catalog);
    this.eligibility = Objects.requireNonNull(eligibility);
    this.calendar = Objects.requireNonNull(calendar);
  }

  @Override
  public Mono<AccountView> execute(OpenAccountCommand command) {
    return Mono.fromCallable(() -> Opening.from(command))
        .flatMap(
            opening ->
                catalog
                    .find(command.product())
                    .map(product -> opening.of(product.requireOffered())))
        .flatMap(opening -> verify(opening).map(checked -> open(opening, checked)))
        .flatMap(opened -> transactions.inTransaction(() -> store(opened)))
        .map(AccountView::from);
  }

  /** Calls Customer Service and Credit Service; nothing is locked or written yet. */
  private Mono<OpeningEligibility> verify(Opening opening) {
    return eligibility
        .requireActive(opening.participants().primaryHolderId())
        .flatMap(
            primary ->
                verifyParticipants(opening, primary)
                    .then(
                        eligibility.openingEligibility(primary, opening.product().eligibility())));
  }

  /** The other participants, then the overdue debt of the primary holder. */
  private Mono<Void> verifyParticipants(Opening opening, CustomerSnapshot primary) {
    if (!opening.product().eligibility().accepts(primary.type(), primary.profile())) {
      // The domain rejects the product; do not ask about anyone else, nor Credit Service.
      return Mono.empty();
    }
    opening.participants().requireAllowedFor(primary.type());
    Set<UUID> others = new LinkedHashSet<>(opening.participants().customerIds());
    others.remove(primary.id());
    return eligibility
        .requireAllActive(others)
        .then(Mono.defer(() -> eligibility.requireNoOverdueDebt(primary.id())));
  }

  private OpenedAccount open(Opening opening, OpeningEligibility checked) {
    PostingContext context = calendar.posting(UUID.randomUUID(), null);
    return Account.open(
        UUID.randomUUID(),
        opening.product(),
        opening.command().currency(),
        checked,
        opening.participants(),
        opening.initialDeposit(),
        context);
  }

  /** One transaction: account and participants, then the opening deposit when there is one. */
  private Mono<Account> store(OpenedAccount opened) {
    Account account = opened.account();
    Mono<Void> stored = accounts.insert(account);
    return opened
        .openingMovement()
        .map(movement -> stored.then(recordOpeningDeposit(account, movement)))
        .orElse(stored)
        .thenReturn(account);
  }

  /** The opening deposit is an operation like any other, so its movement has an operation ID. */
  private Mono<Void> recordOpeningDeposit(Account account, Movement movement) {
    OperationRequest request =
        new OperationRequest(
            movement.operationId(),
            OperationType.OPENING_DEPOSIT,
            account.getId(),
            null,
            movement.amount(),
            null);
    PostingContext context =
        new PostingContext(
            movement.operationId(), movement.occurredAt(), movement.businessDate(), null);
    RecordedOperation recorded =
        RecordedOperation.of(
            request, context, OperationOutcome.of(account.getCurrency(), null, movement));
    return operations
        .claim(request)
        .then(movements.append(movement))
        .then(operations.complete(recorded));
  }

  /**
   * The request after the checks that need no external call, and the product once the catalog has
   * answered.
   */
  private record Opening(
      OpenAccountCommand command,
      AccountParticipants participants,
      BigDecimal initialDeposit,
      CatalogProduct product) {

    static Opening from(OpenAccountCommand command) {
      AccountParticipants participants =
          AccountParticipants.of(
              command.primaryHolderId(), command.holderIds(), command.signerIds());
      BigDecimal deposit =
          command.initialDeposit() == null
              ? Amounts.ZERO
              : Amounts.nonNegative(command.initialDeposit());
      return new Opening(command, participants, deposit, null);
    }

    Opening of(CatalogProduct catalogProduct) {
      return new Opening(command, participants, initialDeposit, catalogProduct);
    }
  }
}
