package com.banking.accountservice.application.port.out;

import com.banking.accountservice.application.model.CustomerSnapshot;
import java.util.UUID;
import reactor.core.publisher.Mono;

/** Customer Service, reached through the API Gateway. */
public interface CustomerDirectoryPort {

  /**
   * The customer, or empty when Customer Service answers that it does not exist. Errors with {@code
   * DependencyUnavailableException} when no valid answer arrives.
   */
  Mono<CustomerSnapshot> findById(UUID customerId);
}
