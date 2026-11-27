package com.banking.accountservice.application.port.out;

import com.banking.accountservice.application.model.ResultPage;
import com.banking.accountservice.application.query.ListAccountMovementsQuery;
import com.banking.accountservice.domain.model.Movement;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Read side of the account history. */
public interface MovementReadPort {

  /** One page of history, newest first, with the total matching the filters. */
  Mono<ResultPage<Movement>> findPage(ListAccountMovementsQuery query);

  /** Balance after the last movement dated before {@code date}; empty when there is none. */
  Mono<BigDecimal> closingBalanceBefore(UUID accountId, LocalDate date);

  /** Movements dated in {@code [from, to]}, in sequence order. */
  Flux<Movement> findBetween(UUID accountId, LocalDate from, LocalDate to);
}
