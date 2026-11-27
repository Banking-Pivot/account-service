package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.OpenAccountCommand;
import com.banking.accountservice.application.model.AccountView;
import reactor.core.publisher.Mono;

/** Opens an account for an eligible customer. */
public interface OpenAccountUseCase {

  Mono<AccountView> execute(OpenAccountCommand command);
}
