package com.banking.accountservice.application.port.out;

import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.query.ListAccountsQuery;
import java.util.UUID;
import reactor.core.publisher.Mono;

/** Read side of the account store. */
public interface AccountReadPort {

  Mono<AccountView> findById(UUID accountId);

  Mono<Boolean> existsById(UUID accountId);

  /** One page ordered by account ID, with the total of accounts matching the filters. */
  Mono<ResultPage<AccountView>> findPage(ListAccountsQuery query);
}
