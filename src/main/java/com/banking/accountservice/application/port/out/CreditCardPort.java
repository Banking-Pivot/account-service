package com.banking.accountservice.application.port.out;

import java.util.UUID;
import reactor.core.publisher.Mono;

/** Credit Service, reached through the API Gateway. */
public interface CreditCardPort {

  /**
   * Whether the customer has an active credit card with the bank. Errors with {@code
   * DependencyUnavailableException} when no valid answer arrives.
   */
  Mono<Boolean> hasActiveCreditCard(UUID customerId);

  /**
   * Whether the customer has debt past its due date in any credit product of the bank. Errors with
   * {@code DependencyUnavailableException} when no valid answer arrives.
   */
  Mono<Boolean> hasOverdueDebt(UUID customerId);
}
