package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.TransferCommand;
import com.banking.accountservice.application.model.OperationResult;
import reactor.core.publisher.Mono;

/** Transfers between two accounts of the bank, idempotently by operationId. */
public interface TransferUseCase {

  Mono<OperationResult> execute(TransferCommand command);
}
