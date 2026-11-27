package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.WithdrawCommand;
import com.banking.accountservice.application.model.OperationResult;
import reactor.core.publisher.Mono;

/** Withdraws from an account, idempotently by operationId. */
public interface WithdrawUseCase {

  Mono<OperationResult> execute(WithdrawCommand command);
}
