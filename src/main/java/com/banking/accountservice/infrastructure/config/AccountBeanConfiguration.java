package com.banking.accountservice.infrastructure.config;

import com.banking.accountservice.application.handler.command.CloseAccountHandler;
import com.banking.accountservice.application.handler.command.CustomerEligibilityVerifier;
import com.banking.accountservice.application.handler.command.DepositHandler;
import com.banking.accountservice.application.handler.command.IdempotentOperationExecutor;
import com.banking.accountservice.application.handler.command.OpenAccountHandler;
import com.banking.accountservice.application.handler.command.ReverseWithdrawalHandler;
import com.banking.accountservice.application.handler.command.SingleAccountPosting;
import com.banking.accountservice.application.handler.command.TransferHandler;
import com.banking.accountservice.application.handler.command.UpdateAccountHandler;
import com.banking.accountservice.application.handler.command.WithdrawHandler;
import com.banking.accountservice.application.handler.query.GenerateProductReportHandler;
import com.banking.accountservice.application.handler.query.GetAccountBalanceHandler;
import com.banking.accountservice.application.handler.query.GetAccountHandler;
import com.banking.accountservice.application.handler.query.GetDailyAverageBalanceHandler;
import com.banking.accountservice.application.handler.query.ListAccountMovementsHandler;
import com.banking.accountservice.application.handler.query.ListAccountsHandler;
import com.banking.accountservice.application.handler.query.VerifyCustomerHandler;
import com.banking.accountservice.application.port.in.CloseAccountUseCase;
import com.banking.accountservice.application.port.in.DepositUseCase;
import com.banking.accountservice.application.port.in.GenerateProductReportUseCase;
import com.banking.accountservice.application.port.in.GetAccountBalanceUseCase;
import com.banking.accountservice.application.port.in.GetAccountUseCase;
import com.banking.accountservice.application.port.in.GetDailyAverageBalanceUseCase;
import com.banking.accountservice.application.port.in.ListAccountMovementsUseCase;
import com.banking.accountservice.application.port.in.ListAccountsUseCase;
import com.banking.accountservice.application.port.in.OpenAccountUseCase;
import com.banking.accountservice.application.port.in.ReverseWithdrawalUseCase;
import com.banking.accountservice.application.port.in.TransferUseCase;
import com.banking.accountservice.application.port.in.UpdateAccountUseCase;
import com.banking.accountservice.application.port.in.VerifyCustomerUseCase;
import com.banking.accountservice.application.port.in.WithdrawUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.port.out.AccountWritePort;
import com.banking.accountservice.application.port.out.CreditCardPort;
import com.banking.accountservice.application.port.out.CustomerDirectoryPort;
import com.banking.accountservice.application.port.out.MovementReadPort;
import com.banking.accountservice.application.port.out.MovementWritePort;
import com.banking.accountservice.application.port.out.OperationLogPort;
import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.application.port.out.ProductReportPort;
import com.banking.accountservice.application.port.out.TransactionPort;
import com.banking.accountservice.application.support.BusinessCalendar;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the application handlers without putting Spring annotations on them. Command handlers use
 * write ports; query handlers use read ports only.
 */
@Configuration
@EnableConfigurationProperties(AccountProperties.class)
public class AccountBeanConfiguration {

  @Bean
  public Clock accountClock() {
    return Clock.systemUTC();
  }

  @Bean
  public BusinessCalendar businessCalendar(Clock clock, AccountProperties properties) {
    return new BusinessCalendar(clock, properties.businessZone());
  }

  @Bean
  public CustomerEligibilityVerifier customerEligibilityVerifier(
      CustomerDirectoryPort customers, CreditCardPort creditCards) {
    return new CustomerEligibilityVerifier(customers, creditCards);
  }

  @Bean
  public IdempotentOperationExecutor idempotentOperationExecutor(
      OperationLogPort operations, TransactionPort transactions) {
    return new IdempotentOperationExecutor(operations, transactions);
  }

  @Bean
  public SingleAccountPosting singleAccountPosting(
      AccountReadPort accountReader,
      AccountWritePort accounts,
      MovementWritePort movements,
      ProductCatalogPort catalog,
      BusinessCalendar calendar) {
    return new SingleAccountPosting(accountReader, accounts, movements, catalog, calendar);
  }

  @Bean
  public OpenAccountUseCase openAccountUseCase(
      AccountWritePort accounts,
      MovementWritePort movements,
      OperationLogPort operations,
      TransactionPort transactions,
      ProductCatalogPort catalog,
      CustomerEligibilityVerifier eligibility,
      BusinessCalendar calendar) {
    return new OpenAccountHandler(
        accounts, movements, operations, transactions, catalog, eligibility, calendar);
  }

  @Bean
  public UpdateAccountUseCase updateAccountUseCase(
      AccountWritePort accounts,
      TransactionPort transactions,
      CustomerEligibilityVerifier eligibility,
      BusinessCalendar calendar) {
    return new UpdateAccountHandler(accounts, transactions, eligibility, calendar);
  }

  @Bean
  public CloseAccountUseCase closeAccountUseCase(
      AccountWritePort accounts, TransactionPort transactions, BusinessCalendar calendar) {
    return new CloseAccountHandler(accounts, transactions, calendar);
  }

  @Bean
  public DepositUseCase depositUseCase(
      IdempotentOperationExecutor executor, SingleAccountPosting posting) {
    return new DepositHandler(executor, posting);
  }

  @Bean
  public WithdrawUseCase withdrawUseCase(
      IdempotentOperationExecutor executor, SingleAccountPosting posting) {
    return new WithdrawHandler(executor, posting);
  }

  @Bean
  public ReverseWithdrawalUseCase reverseWithdrawalUseCase(
      IdempotentOperationExecutor executor,
      SingleAccountPosting posting,
      OperationLogPort operations) {
    return new ReverseWithdrawalHandler(executor, posting, operations);
  }

  @Bean
  public TransferUseCase transferUseCase(
      IdempotentOperationExecutor executor,
      AccountReadPort accountReader,
      AccountWritePort accounts,
      MovementWritePort movements,
      ProductCatalogPort catalog,
      BusinessCalendar calendar) {
    return new TransferHandler(executor, accountReader, accounts, movements, catalog, calendar);
  }

  @Bean
  public GetAccountUseCase getAccountUseCase(AccountReadPort accounts) {
    return new GetAccountHandler(accounts);
  }

  @Bean
  public VerifyCustomerUseCase verifyCustomerUseCase(
      CustomerDirectoryPort customers, CustomerEligibilityVerifier eligibility) {
    return new VerifyCustomerHandler(customers, eligibility);
  }

  @Bean
  public ListAccountsUseCase listAccountsUseCase(AccountReadPort accounts) {
    return new ListAccountsHandler(accounts);
  }

  @Bean
  public GetAccountBalanceUseCase getAccountBalanceUseCase(
      AccountReadPort accounts, ProductCatalogPort catalog, BusinessCalendar calendar) {
    return new GetAccountBalanceHandler(accounts, catalog, calendar);
  }

  @Bean
  public ListAccountMovementsUseCase listAccountMovementsUseCase(
      AccountReadPort accounts, MovementReadPort movements) {
    return new ListAccountMovementsHandler(accounts, movements);
  }

  @Bean
  public GetDailyAverageBalanceUseCase getDailyAverageBalanceUseCase(
      AccountReadPort accounts,
      MovementReadPort movements,
      ProductCatalogPort catalog,
      BusinessCalendar calendar) {
    return new GetDailyAverageBalanceHandler(accounts, movements, catalog, calendar);
  }

  @Bean
  public GenerateProductReportUseCase generateProductReportUseCase(
      ProductReportPort reports, BusinessCalendar calendar) {
    return new GenerateProductReportHandler(reports, calendar);
  }
}
