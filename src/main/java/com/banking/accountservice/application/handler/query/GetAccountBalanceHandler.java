package com.banking.accountservice.application.handler.query;

import com.banking.accountservice.application.exception.AccountNotFoundException;
import com.banking.accountservice.application.model.AccountBalanceView;
import com.banking.accountservice.application.model.AccountView;
import com.banking.accountservice.application.model.MonthlyUsageView;
import com.banking.accountservice.application.port.in.GetAccountBalanceUseCase;
import com.banking.accountservice.application.port.out.AccountReadPort;
import com.banking.accountservice.application.port.out.ProductCatalogPort;
import com.banking.accountservice.application.query.GetAccountBalanceQuery;
import com.banking.accountservice.application.support.BusinessCalendar;
import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.AccountStatus;
import com.banking.accountservice.domain.model.vo.MonthlyUsage;
import com.banking.accountservice.domain.model.vo.ProductPolicy;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import reactor.core.publisher.Mono;

/**
 * Balance with the usage of the current business month, measured against the terms the catalog of
 * Product Service has now. A counter stored in an earlier month reads as zero: the month changed
 * and no operation has happened yet.
 */
public class GetAccountBalanceHandler implements GetAccountBalanceUseCase {

  private final AccountReadPort accounts;
  private final ProductCatalogPort catalog;
  private final BusinessCalendar calendar;

  /**
   * Creates the handler with the account reader, the product catalog that gives the current terms
   * and the calendar that decides the current business month.
   */
  public GetAccountBalanceHandler(
      AccountReadPort accounts, ProductCatalogPort catalog, BusinessCalendar calendar) {
    this.accounts = Objects.requireNonNull(accounts);
    this.catalog = Objects.requireNonNull(catalog);
    this.calendar = Objects.requireNonNull(calendar);
  }

  @Override
  public Mono<AccountBalanceView> execute(GetAccountBalanceQuery query) {
    return accounts
        .findById(query.accountId())
        .switchIfEmpty(Mono.error(() -> new AccountNotFoundException(query.accountId())))
        .flatMap(
            account ->
                catalog
                    .find(account.product())
                    .map(product -> toBalance(account, product.policyFor(account.currency()))));
  }

  private AccountBalanceView toBalance(AccountView account, ProductPolicy policy) {
    LocalDate today = calendar.today();
    MonthlyUsage usage = account.usage().asOf(YearMonth.from(today));
    return new AccountBalanceView(
        account.id(),
        account.product(),
        account.currency(),
        account.balance(),
        account.status(),
        calendar.now(),
        MonthlyUsageView.of(usage, policy),
        policy.monthlyMaintenanceFee(),
        policy.operationDayOfMonth(),
        nextOperationDate(account, policy, usage, today));
  }

  /**
   * Fixed term only: this month's operation day while it has not passed and has not been used,
   * otherwise next month's. {@code null} for other products and closed accounts.
   */
  static LocalDate nextOperationDate(
      AccountView account, ProductPolicy policy, MonthlyUsage usage, LocalDate today) {
    if (account.product() != AccountProduct.FIXED_TERM
        || account.status() != AccountStatus.ACTIVE) {
      return null;
    }
    YearMonth month = YearMonth.from(today);
    LocalDate thisMonth = policy.operationDateIn(month);
    boolean available = !today.isAfter(thisMonth) && !policy.limitReached(usage.movements());
    return available ? thisMonth : policy.operationDateIn(month.plusMonths(1));
  }
}
