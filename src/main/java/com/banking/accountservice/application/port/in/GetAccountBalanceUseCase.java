package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.AccountBalanceView;
import com.banking.accountservice.application.query.GetAccountBalanceQuery;
import reactor.core.publisher.Mono;

/** Reads the balance and the monthly usage of an account. */
public interface GetAccountBalanceUseCase {

  Mono<AccountBalanceView> execute(GetAccountBalanceQuery query);
}
