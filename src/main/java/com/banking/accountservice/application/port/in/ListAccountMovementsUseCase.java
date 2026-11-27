package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.query.ListAccountMovementsQuery;
import com.banking.accountservice.domain.model.Movement;
import reactor.core.publisher.Mono;

/** Lists the movement history of an account. */
public interface ListAccountMovementsUseCase {

  Mono<ResultPage<Movement>> execute(ListAccountMovementsQuery query);
}
