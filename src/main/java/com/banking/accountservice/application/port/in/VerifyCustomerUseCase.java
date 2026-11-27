package com.banking.accountservice.application.port.in;

import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.query.VerifyCustomerQuery;
import reactor.core.publisher.Mono;

/** Verifies the customer behind an account for another service. */
public interface VerifyCustomerUseCase {

  /**
   * The customer, with its identity document, when it is ACTIVE and, if the query asks for it, has
   * no overdue debt. Errors with a rule violation (CUSTOMER_INACTIVE, OVERDUE_DEBT) when it is
   * refused and with {@code DependencyUnavailableException} when Customer Service or Credit Service
   * gives no valid answer.
   */
  Mono<CustomerSnapshot> execute(VerifyCustomerQuery query);
}
