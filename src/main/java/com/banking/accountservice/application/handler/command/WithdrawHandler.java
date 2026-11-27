package com.banking.accountservice.application.handler.command;

import com.banking.accountservice.application.command.WithdrawCommand;
import com.banking.accountservice.application.model.OperationRequest;
import com.banking.accountservice.application.model.OperationResult;
import com.banking.accountservice.application.port.in.WithdrawUseCase;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.enums.OperationType;
import java.util.Objects;
import reactor.core.publisher.Mono;

/** Withdrawal, idempotent by operationId. */
public class WithdrawHandler implements WithdrawUseCase {

  private final IdempotentOperationExecutor executor;
  private final SingleAccountPosting posting;

  public WithdrawHandler(IdempotentOperationExecutor executor, SingleAccountPosting posting) {
    this.executor = Objects.requireNonNull(executor);
    this.posting = Objects.requireNonNull(posting);
  }

  @Override
  public Mono<OperationResult> execute(WithdrawCommand command) {
    return Mono.fromCallable(
            () ->
                new OperationRequest(
                    command.operationId(),
                    OperationType.WITHDRAWAL,
                    command.accountId(),
                    null,
                    command.amount(),
                    command.description()))
        .flatMap(
            request ->
                executor.execute(
                    request,
                    () -> posting.termsOf(request.accountId(), command.expectedCurrency()),
                    terms -> posting.post(request, terms, Account::withdraw)));
  }
}
