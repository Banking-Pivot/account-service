package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.DepositCommand;
import com.banking.accountservice.application.model.OperationResult;
import reactor.core.publisher.Mono;

/** Deposits into an account, idempotently by operationId. */
public interface DepositUseCase {

  Mono<OperationResult> execute(DepositCommand command);
}
