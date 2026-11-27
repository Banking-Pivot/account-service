package com.banking.accountservice.application.handler.query;

import com.banking.accountservice.application.handler.command.CustomerEligibilityVerifier;
import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.port.in.VerifyCustomerUseCase;
import com.banking.accountservice.application.port.out.CustomerDirectoryPort;
import com.banking.accountservice.application.query.VerifyCustomerQuery;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import java.util.Objects;
import java.util.UUID;
import reactor.core.publisher.Mono;

/**
 * Verifies the customer behind an account: it must be an ACTIVE customer of Customer Service and,
 * when the query asks for it, have no overdue debt in Credit Service. Reads only.
 *
 * <p>A customer Customer Service does not know is refused like an inactive one.
 */
public class VerifyCustomerHandler implements VerifyCustomerUseCase {

  private final CustomerDirectoryPort customers;
  private final CustomerEligibilityVerifier eligibility;

  /** Creates the handler with Customer Service and the checks shared with the account opening. */
  public VerifyCustomerHandler(
      CustomerDirectoryPort customers, CustomerEligibilityVerifier eligibility) {
    this.customers = Objects.requireNonNull(customers);
    this.eligibility = Objects.requireNonNull(eligibility);
  }

  @Override
  public Mono<CustomerSnapshot> execute(VerifyCustomerQuery query) {
    UUID customerId = query.customerId();
    Mono<CustomerSnapshot> active =
        customers
            .findById(customerId)
            .filter(CustomerSnapshot::active)
            .switchIfEmpty(
                Mono.error(
                    () ->
                        new AccountRuleViolationException(
                            RuleViolation.CUSTOMER_INACTIVE,
                            "Customer " + customerId + " is not an active customer.")));
    if (!query.requireNoOverdueDebt()) {
      return active;
    }
    return active.flatMap(
        customer -> eligibility.requireNoOverdueDebt(customerId).thenReturn(customer));
  }
}
