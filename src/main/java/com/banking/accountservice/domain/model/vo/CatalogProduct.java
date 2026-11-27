package com.banking.accountservice.domain.model.vo;

import com.banking.accountservice.domain.exception.AccountRuleViolationException;
import com.banking.accountservice.domain.exception.RuleViolation;
import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import java.util.Map;
import java.util.Objects;

/**
 * A product as the catalog of Product Service describes it at this moment: who can open it and its
 * terms in every currency. Account Service keeps no copy; it asks again for every operation, so a
 * change in the catalog applies to the next one.
 *
 * @param offered {@code false} once the bank retires the product: no new accounts, while the
 *     accounts already opened keep operating under its terms
 * @param policies terms per currency, one entry for every {@link CurrencyCode}
 */
public record CatalogProduct(
    AccountProduct product,
    boolean offered,
    ProductEligibility eligibility,
    Map<CurrencyCode, ProductPolicy> policies) {

  /** Requires the product and its eligibility, and terms of this product for every currency. */
  public CatalogProduct {
    Objects.requireNonNull(product, "product");
    Objects.requireNonNull(eligibility, "eligibility");
    policies = Map.copyOf(policies);
    for (CurrencyCode currency : CurrencyCode.values()) {
      ProductPolicy policy = policies.get(currency);
      if (policy == null || policy.product() != product || policy.currency() != currency) {
        throw new IllegalArgumentException(product + " has no terms for " + currency + ".");
      }
    }
  }

  public ProductPolicy policyFor(CurrencyCode currency) {
    return policies.get(Objects.requireNonNull(currency, "currency"));
  }

  /** This product, which must still be offered to open an account with it. */
  public CatalogProduct requireOffered() {
    if (!offered) {
      throw new AccountRuleViolationException(
          RuleViolation.PRODUCT_NOT_AVAILABLE, product + " is no longer offered by the bank.");
    }
    return this;
  }
}
