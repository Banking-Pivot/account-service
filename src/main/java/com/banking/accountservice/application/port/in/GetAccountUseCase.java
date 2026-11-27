package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.query.GetAccountQuery;
import reactor.core.publisher.Mono;

/** Reads one account. */
public interface GetAccountUseCase {

  Mono<AccountView> execute(GetAccountQuery query);
}
