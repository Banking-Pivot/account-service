package com.banking.accountservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.banking.accountservice.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class AccountServiceApplicationTests extends PostgresIntegrationTest {

  @Autowired private ApplicationContext context;

  @Test
  void contextLoads() {
    assertThat(context.getBeansOfType(AccountServiceApplication.class)).hasSize(1);
    assertThat(context.getEnvironment().getProperty("spring.application.name"))
        .isEqualTo("account-service");
  }
}
