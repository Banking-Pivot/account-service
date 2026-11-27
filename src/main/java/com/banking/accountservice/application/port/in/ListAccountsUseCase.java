package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.query.ListAccountsQuery;
import reactor.core.publisher.Mono;

/** Lists accounts page by page. */
public interface ListAccountsUseCase {

  Mono<ResultPage<AccountView>> execute(ListAccountsQuery query);
}
