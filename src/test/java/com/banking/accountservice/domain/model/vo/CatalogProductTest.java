package com.banking.accountservice.domain.model.vo;

import static com.banking.accountservice.domain.model.Policies.PERSONAL_STANDARD;
import static com.banking.accountservice.domain.model.Policies.SAVINGS;
import static com.banking.accountservice.domain.model.Policies.bankEligibility;
import static com.banking.accountservice.domain.model.Policies.catalog;
import static com.banking.accountservice.domain.model.Policies.money;
import static com.banking.accountservice.domain.model.Policies.on;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.Account;
import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the catalog says about a product decides who opens it and under which terms. */
class CatalogProductTest {

  private static final LocalDate NOV_16 = LocalDate.of(2026, 11, 16);

  @Test
  void hasTheTermsOfEveryCurrency() {
    CatalogProduct product = catalog(SAVINGS);

    assertThat(product.policyFor(CurrencyCode.PEN).currency()).isEqualTo(CurrencyCode.PEN);
    assertThat(product.policyFor(CurrencyCode.USD).currency()).isEqualTo(CurrencyCode.USD);
    assertThat(product.policyFor(CurrencyCode.USD).monthlyMovementLimit()).isEqualTo(10);
  }

  @Test
  void rejectsACatalogAnswerWithoutACurrencyOrWithTheTermsOfAnotherProduct() {
    ProductEligibility eligibility = bankEligibility(AccountProduct.SAVINGS);

    assertThatThrownBy(
            () ->
                new CatalogProduct(
                    AccountProduct.SAVINGS, true, eligibility, Map.of(CurrencyCode.PEN, SAVINGS)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("SAVINGS has no terms for USD");
    assertThatThrownBy(
            () ->
                new CatalogProduct(
                    AccountProduct.VIP_SAVINGS, true, eligibility, catalog(SAVINGS).policies()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void retiredProductCannotBeOpened() {
    CatalogProduct retired = catalog(SAVINGS, bankEligibility(AccountProduct.SAVINGS), false);

    assertThat(catalog(SAVINGS).requireOffered().product()).isEqualTo(AccountProduct.SAVINGS);
    assertViolation(retired::requireOffered, RuleViolation.PRODUCT_NOT_AVAILABLE);
    assertViolation(() -> open(retired, PERSONAL_STANDARD), RuleViolation.PRODUCT_NOT_AVAILABLE);
  }

  @Test
  void theCatalogDecidesWhoOpensTheProduct() {
    OpeningEligibility business =
        new OpeningEligibility(CustomerType.BUSINESS, CustomerProfile.STANDARD, false);
    OpeningEligibility personalWithCard =
        new OpeningEligibility(CustomerType.PERSONAL, CustomerProfile.STANDARD, true);
    CatalogProduct openToCompanies =
        catalog(
            SAVINGS,
            new ProductEligibility(
                Set.of(CustomerType.PERSONAL, CustomerType.BUSINESS), null, false),
            true);
    CatalogProduct withCard =
        catalog(SAVINGS, new ProductEligibility(Set.of(CustomerType.PERSONAL), null, true), true);

    assertViolation(() -> open(catalog(SAVINGS), business), RuleViolation.PRODUCT_NOT_ALLOWED);
    assertThat(open(openToCompanies, business).getCustomerType()).isEqualTo(CustomerType.BUSINESS);
    assertViolation(() -> open(withCard, PERSONAL_STANDARD), RuleViolation.CREDIT_CARD_REQUIRED);
    assertThat(open(withCard, personalWithCard).getProduct()).isEqualTo(AccountProduct.SAVINGS);
  }

  @Test
  void eligibilityAcceptsTheListedTypesAndTheRequiredProfileOnly() {
    ProductEligibility anyPersonal =
        new ProductEligibility(Set.of(CustomerType.PERSONAL), null, false);
    ProductEligibility vipOnly =
        new ProductEligibility(Set.of(CustomerType.PERSONAL), CustomerProfile.VIP, true);

    assertThat(anyPersonal.accepts(CustomerType.PERSONAL, CustomerProfile.STANDARD)).isTrue();
    assertThat(anyPersonal.accepts(CustomerType.PERSONAL, CustomerProfile.VIP)).isTrue();
    assertThat(anyPersonal.accepts(CustomerType.BUSINESS, CustomerProfile.STANDARD)).isFalse();
    assertThat(vipOnly.accepts(CustomerType.PERSONAL, CustomerProfile.VIP)).isTrue();
    assertThat(vipOnly.accepts(CustomerType.PERSONAL, CustomerProfile.STANDARD)).isFalse();
    assertThatThrownBy(() -> new ProductEligibility(Set.of(), null, false))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Account open(CatalogProduct product, OpeningEligibility customer) {
    return Account.open(
            UUID.randomUUID(),
            product,
            CurrencyCode.PEN,
            customer,
            AccountParticipants.of(UUID.randomUUID(), null, null),
            money("0"),
            on(NOV_16))
        .account();
  }

  private static void assertViolation(Runnable action, RuleViolation expected) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            AccountRuleViolationException.class,
            violation -> assertThat(violation.violation()).isEqualTo(expected));
  }
}
