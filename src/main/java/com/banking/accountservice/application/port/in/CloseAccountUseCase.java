package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.CloseAccountCommand;
import reactor.core.publisher.Mono;

/** Closes an account with a zero balance, keeping its history. */
public interface CloseAccountUseCase {

  Mono<Void> execute(CloseAccountCommand command);
}
