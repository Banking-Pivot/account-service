package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.DailyAverageBalanceView;
import com.banking.accountservice.application.query.GetDailyAverageBalanceQuery;
import reactor.core.publisher.Mono;

/** Computes the average daily balance of a business month. */
public interface GetDailyAverageBalanceUseCase {

  Mono<DailyAverageBalanceView> execute(GetDailyAverageBalanceQuery query);
}
