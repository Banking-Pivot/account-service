package com.banking.accountservice.infrastructure.adapter.in.kafka;

import com.banking.accountservice.infrastructure.adapter.in.rest.generated.model.AccountResponse;
import com.banking.accountservice.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * The REST API does not depend on Kafka: with no broker to connect to, the service still starts and
 * still moves money over HTTP.
 */
@TestPropertySource(
    properties = {
      // Nothing listens there, so every connection is refused at once.
      "spring.kafka.bootstrap-servers=localhost:1",
      "spring.kafka.admin.operation-timeout=2s"
    })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class KafkaUnavailableApiTest extends PostgresIntegrationTest {

  @Test
  void theServiceStartsAndServesRestWithoutTheBroker() {
    AccountResponse account = openSavings(personalCustomer(), "100.00");

    deposit(account.getId(), "50.00");
    withdraw(account.getId(), "30.00");

    assertMoney(storedBalance(account.getId()), "120.00");
  }
}
