package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.command.DepositCommand;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.OperationResult;
import com.banking.accountservice.application.port.in.DepositUseCase;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.enums.OperationType;
import java.util.Objects;
import reactor.core.publisher.Mono;

/** Deposit, idempotent by operationId. */
public class DepositHandler implements DepositUseCase {

  private final IdempotentOperationExecutor executor;
  private final SingleAccountPosting posting;

  public DepositHandler(IdempotentOperationExecutor executor, SingleAccountPosting posting) {
    this.executor = Objects.requireNonNull(executor);
    this.posting = Objects.requireNonNull(posting);
  }

  @Override
  public Mono<OperationResult> execute(DepositCommand command) {
    return Mono.fromCallable(
            () ->
                new OperationRequest(
                    command.operationId(),
                    OperationType.DEPOSIT,
                    command.accountId(),
                    null,
                    command.amount(),
                    command.description()))
        .flatMap(
            request ->
                executor.execute(
                    request,
                    () -> posting.termsOf(request.accountId(), command.expectedCurrency()),
                    terms -> posting.post(request, terms, Account::deposit)));
  }
}
