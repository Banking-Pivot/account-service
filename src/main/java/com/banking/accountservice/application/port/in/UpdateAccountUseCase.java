package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.command.UpdateAccountCommand;
import com.banking.accountservice.application.model.AccountView;
import reactor.core.publisher.Mono;

/** Replaces the holders and authorized signers of an account. */
public interface UpdateAccountUseCase {

  Mono<AccountView> execute(UpdateAccountCommand command);
}
