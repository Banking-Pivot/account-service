package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.ReverseWithdrawalCommand;
import com.banking.accountservice.application.model.OperationResult;
import reactor.core.publisher.Mono;

/**
 * Returns the amount and the fee of a withdrawal to its account, idempotently by operationId and at
 * most once per withdrawal.
 */
public interface ReverseWithdrawalUseCase {

  Mono<OperationResult> execute(ReverseWithdrawalCommand command);
}
