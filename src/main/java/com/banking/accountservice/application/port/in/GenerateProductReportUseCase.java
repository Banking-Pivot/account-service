package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.ProductReport;
import com.banking.accountservice.application.query.GenerateProductReportQuery;
import reactor.core.publisher.Mono;

/** Builds the report by product for a date range. */
public interface GenerateProductReportUseCase {

  Mono<ProductReport> execute(GenerateProductReportQuery query);
}
