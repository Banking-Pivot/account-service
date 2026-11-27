package com.banking.accountservice.application.handler.query;

import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.port.in.ListAccountsUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.query.ListAccountsQuery;
import java.util.Objects;
import reactor.core.publisher.Mono;

/** Lists accounts page by page, optionally filtered by holder, product and status. */
public class ListAccountsHandler implements ListAccountsUseCase {

  private final AccountReadPort accounts;

  public ListAccountsHandler(AccountReadPort accounts) {
    this.accounts = Objects.requireNonNull(accounts);
  }

  @Override
  public Mono<ResultPage<AccountView>> execute(ListAccountsQuery query) {
    return accounts.findPage(query);
  }
}
