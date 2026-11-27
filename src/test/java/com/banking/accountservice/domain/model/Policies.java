package com.banking.accountservice.domain.model;

import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import com.banking.accountservice.domain.model.vo.AccountParticipants;
import com.banking.accountservice.domain.model.vo.CatalogProduct;
import com.banking.accountservice.domain.model.vo.OpeningEligibility;
import com.banking.accountservice.domain.model.vo.PostingContext;
import com.banking.accountservice.domain.model.vo.ProductEligibility;
import com.banking.accountservice.domain.model.vo.ProductPolicy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** PEN terms equal to the catalog the stub Gateway serves, for domain unit tests. */
public final class Policies {

  public static final ProductPolicy SAVINGS =
      new ProductPolicy(
          AccountProduct.SAVINGS,
          CurrencyCode.PEN,
          money("0"),
          5,
          money("2.50"),
          10,
          money("0"),
          null,
          null);
  public static final ProductPolicy VIP_SAVINGS =
      new ProductPolicy(
          AccountProduct.VIP_SAVINGS,
          CurrencyCode.PEN,
          money("1000"),
          10,
          money("1.50"),
          20,
          money("0"),
          money("1000"),
          null);
  public static final ProductPolicy CHECKING =
      new ProductPolicy(
          AccountProduct.CHECKING,
          CurrencyCode.PEN,
          money("0"),
          20,
          money("1.00"),
          null,
          money("12.00"),
          null,
          null);
  public static final ProductPolicy SME_CHECKING =
      new ProductPolicy(
          AccountProduct.SME_CHECKING,
          CurrencyCode.PEN,
          money("0"),
          50,
          money("0.80"),
          null,
          money("0"),
          null,
          null);
  public static final ProductPolicy FIXED_TERM =
      new ProductPolicy(
          AccountProduct.FIXED_TERM,
          CurrencyCode.PEN,
          money("1000"),
          1,
          money("0"),
          1,
          money("0"),
          null,
          15);

  public static final OpeningEligibility PERSONAL_STANDARD =
      new OpeningEligibility(CustomerType.PERSONAL, CustomerProfile.STANDARD, false);

  private Policies() {}

  public static BigDecimal money(String value) {
    return new BigDecimal(value);
  }

  public static PostingContext on(LocalDate businessDate) {
    return new PostingContext(
        UUID.randomUUID(),
        businessDate.atTime(15, 0).toInstant(ZoneOffset.UTC),
        businessDate,
        null);
  }

  /** The product as the bank offers it, with these terms in every currency. */
  public static CatalogProduct catalog(ProductPolicy policy) {
    return catalog(policy, bankEligibility(policy.product()), true);
  }

  public static CatalogProduct catalog(
      ProductPolicy policy, ProductEligibility eligibility, boolean offered) {
    Map<CurrencyCode, ProductPolicy> policies = new EnumMap<>(CurrencyCode.class);
    for (CurrencyCode currency : CurrencyCode.values()) {
      policies.put(
          currency,
          new ProductPolicy(
              policy.product(),
              currency,
              policy.openingMinimum(),
              policy.freeMonthlyMovements(),
              policy.movementFee(),
              policy.monthlyMovementLimit(),
              policy.monthlyMaintenanceFee(),
              policy.minimumDailyAverageBalance(),
              policy.operationDayOfMonth()));
    }
    return new CatalogProduct(policy.product(), offered, eligibility, policies);
  }

  /** Who can open each product in the catalog the bank starts with. */
  public static ProductEligibility bankEligibility(AccountProduct product) {
    return switch (product) {
      case SAVINGS, FIXED_TERM ->
          new ProductEligibility(Set.of(CustomerType.PERSONAL), null, false);
      case VIP_SAVINGS ->
          new ProductEligibility(Set.of(CustomerType.PERSONAL), CustomerProfile.VIP, true);
      case CHECKING ->
          new ProductEligibility(Set.of(CustomerType.PERSONAL, CustomerType.BUSINESS), null, false);
      case SME_CHECKING ->
          new ProductEligibility(Set.of(CustomerType.BUSINESS), CustomerProfile.SME, true);
    };
  }

  public static Account open(
      ProductPolicy policy, OpeningEligibility eligibility, String deposit, LocalDate date) {
    UUID holder = UUID.randomUUID();
    return Account.open(
            UUID.randomUUID(),
            catalog(policy),
            policy.currency(),
            eligibility,
            AccountParticipants.of(holder, null, null),
            money(deposit),
            on(date))
        .account();
  }
}
