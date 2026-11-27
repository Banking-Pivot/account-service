package com.banking.accountservice.application.handler.query;

import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.port.in.GetAccountUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.query.GetAccountQuery;
import java.util.Objects;
import reactor.core.publisher.Mono;

/** Reads one account, ACTIVE or CLOSED. */
public class GetAccountHandler implements GetAccountUseCase {

  private final AccountReadPort accounts;

  public GetAccountHandler(AccountReadPort accounts) {
    this.accounts = Objects.requireNonNull(accounts);
  }

  @Override
  public Mono<AccountView> execute(GetAccountQuery query) {
    return accounts
        .findById(query.accountId())
        .switchIfEmpty(Mono.error(() -> new AccountNotFoundException(query.accountId())));
  }
}
