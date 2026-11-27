package com.banking.accountservice.application.handler.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.application.exception.DependencyUnavailableException;
import com.banking.accountservice.application.handler.command.CustomerEligibilityVerifier;
import com.banking.accountservice.application.model.CustomerSnapshot;
import com.banking.accountservice.application.port.out.CreditCardPort;
import com.banking.accountservice.application.query.VerifyCustomerQuery;
import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class VerifyCustomerHandlerTest {

  private static final UUID CUSTOMER = UUID.randomUUID();

  private final AtomicInteger debtQuestions = new AtomicInteger();

  @Test
  void anActiveCustomerIsReturnedWithItsDocumentWithoutAskingAboutDebt() {
    VerifyCustomerHandler handler = handler(Mono.just(customer(true)), Mono.just(true));

    StepVerifier.create(handler.execute(new VerifyCustomerQuery(CUSTOMER, false)))
        .assertNext(
            customer -> {
              assertThat(customer.documentType()).isEqualTo("DNI");
              assertThat(customer.documentNumber()).isEqualTo("12345678");
            })
        .verifyComplete();
    assertThat(debtQuestions).hasValue(0);
  }

  @Test
  void anActiveCustomerWithoutOverdueDebtPassesWhenTheQueryAsksForIt() {
    VerifyCustomerHandler handler = handler(Mono.just(customer(true)), Mono.just(false));

    StepVerifier.create(handler.execute(new VerifyCustomerQuery(CUSTOMER, true)))
        .expectNext(customer(true))
        .verifyComplete();
    assertThat(debtQuestions).hasValue(1);
  }

  @Test
  void overdueDebtRefusesTheCustomerWhenTheQueryAsksForIt() {
    VerifyCustomerHandler handler = handler(Mono.just(customer(true)), Mono.just(true));

    StepVerifier.create(handler.execute(new VerifyCustomerQuery(CUSTOMER, true)))
        .verifyErrorSatisfies(failure -> assertViolation(failure, RuleViolation.OVERDUE_DEBT));
  }

  @Test
  void anInactiveOrUnknownCustomerIsRefusedBeforeAskingAboutDebt() {
    VerifyCustomerHandler inactive = handler(Mono.just(customer(false)), Mono.just(true));
    VerifyCustomerHandler unknown = handler(Mono.empty(), Mono.just(true));

    StepVerifier.create(inactive.execute(new VerifyCustomerQuery(CUSTOMER, true)))
        .verifyErrorSatisfies(failure -> assertViolation(failure, RuleViolation.CUSTOMER_INACTIVE));
    StepVerifier.create(unknown.execute(new VerifyCustomerQuery(CUSTOMER, true)))
        .verifyErrorSatisfies(failure -> assertViolation(failure, RuleViolation.CUSTOMER_INACTIVE));
    assertThat(debtQuestions).hasValue(0);
  }

  @Test
  void noAnswerOfADependencyIsNotARefusal() {
    DependencyUnavailableException unavailable =
        new DependencyUnavailableException("Customer Service", new IllegalStateException());
    VerifyCustomerHandler withoutCustomers = handler(Mono.error(unavailable), Mono.just(false));
    VerifyCustomerHandler withoutCredits =
        handler(Mono.just(customer(true)), Mono.error(unavailable));

    StepVerifier.create(withoutCustomers.execute(new VerifyCustomerQuery(CUSTOMER, false)))
        .verifyErrorSatisfies(failure -> assertThat(failure).isSameAs(unavailable));
    StepVerifier.create(withoutCredits.execute(new VerifyCustomerQuery(CUSTOMER, true)))
        .verifyErrorSatisfies(failure -> assertThat(failure).isSameAs(unavailable));
  }

  private static void assertViolation(Throwable failure, RuleViolation expected) {
    assertThat(failure).isInstanceOf(AccountRuleViolationException.class);
    assertThat(((AccountRuleViolationException) failure).violation()).isEqualTo(expected);
    assertThat(failure).hasMessageContaining(CUSTOMER.toString());
  }

  private static CustomerSnapshot customer(boolean active) {
    return new CustomerSnapshot(
        CUSTOMER, CustomerType.PERSONAL, CustomerProfile.STANDARD, active, "DNI", "12345678");
  }

  private VerifyCustomerHandler handler(Mono<CustomerSnapshot> customer, Mono<Boolean> overdue) {
    CreditCardPort credits =
        new CreditCardPort() {
          @Override
          public Mono<Boolean> hasActiveCreditCard(UUID customerId) {
            return Mono.error(new AssertionError("The credit card is not asked for."));
          }

          @Override
          public Mono<Boolean> hasOverdueDebt(UUID customerId) {
            debtQuestions.incrementAndGet();
            return overdue;
          }
        };
    return new VerifyCustomerHandler(
        customerId -> customer, new CustomerEligibilityVerifier(customerId -> customer, credits));
  }
}
