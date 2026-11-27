package com.banking.accountservice.application.handler.query;

import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.port.in.ListAccountMovementsUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.port.out.MovementReadPort;
import com.banking.accountservice.application.query.ListAccountMovementsQuery;
import com.banking.accountservice.domain.model.Movement;
import java.util.Objects;
import reactor.core.publisher.Mono;

/** History of an account, newest first. Closed accounts keep their history. */
public class ListAccountMovementsHandler implements ListAccountMovementsUseCase {

  private final AccountReadPort accounts;
  private final MovementReadPort movements;

  public ListAccountMovementsHandler(AccountReadPort accounts, MovementReadPort movements) {
    this.accounts = Objects.requireNonNull(accounts);
    this.movements = Objects.requireNonNull(movements);
  }

  @Override
  public Mono<ResultPage<Movement>> execute(ListAccountMovementsQuery query) {
    return accounts
        .existsById(query.accountId())
        .flatMap(
            exists ->
                Boolean.TRUE.equals(exists)
                    ? movements.findPage(query)
                    : Mono.error(new AccountNotFoundException(query.accountId())));
  }
}
