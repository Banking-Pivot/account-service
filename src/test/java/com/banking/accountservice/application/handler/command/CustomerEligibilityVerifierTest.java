package com.banking.accountservice.application.handler.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.application.exception.DependencyUnavailableException;
import com.banking.accountservice.application.port.out.CreditCardPort;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class CustomerEligibilityVerifierTest {

  private static final UUID CUSTOMER = UUID.randomUUID();

  @Test
  void aCustomerWithoutOverdueDebtPasses() {
    StepVerifier.create(verifier(Mono.just(false)).requireNoOverdueDebt(CUSTOMER)).verifyComplete();
  }

  @Test
  void aCustomerWithOverdueDebtIsRefused() {
    StepVerifier.create(verifier(Mono.just(true)).requireNoOverdueDebt(CUSTOMER))
        .verifyErrorSatisfies(
            failure -> {
              assertThat(failure).isInstanceOf(AccountRuleViolationException.class);
              assertThat(((AccountRuleViolationException) failure).violation())
                  .isEqualTo(RuleViolation.OVERDUE_DEBT);
              assertThat(failure)
                  .hasMessage("Customer " + CUSTOMER + " has overdue debt in a credit product.");
            });
  }

  @Test
  void noAnswerOfCreditServiceIsNotARefusal() {
    DependencyUnavailableException unavailable =
        new DependencyUnavailableException("Credit Service", new IllegalStateException());

    StepVerifier.create(verifier(Mono.error(unavailable)).requireNoOverdueDebt(CUSTOMER))
        .verifyErrorSatisfies(failure -> assertThat(failure).isSameAs(unavailable));
  }

  private static CustomerEligibilityVerifier verifier(Mono<Boolean> overdue) {
    CreditCardPort credits =
        new CreditCardPort() {
          @Override
          public Mono<Boolean> hasActiveCreditCard(UUID customerId) {
            return Mono.error(new AssertionError("The credit card is not asked for."));
          }

          @Override
          public Mono<Boolean> hasOverdueDebt(UUID customerId) {
            return overdue;
          }
        };
    return new CustomerEligibilityVerifier(
        customerId -> Mono.error(new AssertionError("The customer is not asked for.")), credits);
  }
}
