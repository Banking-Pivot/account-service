package com.banking.accountservice.domain.model.vo;

import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.util.Objects;

/**
 * What Customer Service and Credit Service said about the primary holder, collected before the
 * account is created.
 *
 * @param hasActiveCreditCard only meaningful for products that require a credit card
 */
public record OpeningEligibility(
    CustomerType customerType, CustomerProfile customerProfile, boolean hasActiveCreditCard) {

  public OpeningEligibility {
    Objects.requireNonNull(customerType, "customerType");
    Objects.requireNonNull(customerProfile, "customerProfile");
  }
}
