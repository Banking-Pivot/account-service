package com.banking.accountservice.domain.model.vo;

import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.util.Objects;
import java.util.Set;

/**
 * Who can open a product, as defined in the product catalog.
 *
 * @param customerTypes customer types the product accepts, never empty
 * @param requiredProfile profile the customer must have, {@code null} when any profile works
 * @param requiresCreditCard whether the customer needs an active credit card at opening
 */
public record ProductEligibility(
    Set<CustomerType> customerTypes, CustomerProfile requiredProfile, boolean requiresCreditCard) {

  /** Requires at least one customer type and keeps an unmodifiable copy of the set. */
  public ProductEligibility {
    Objects.requireNonNull(customerTypes, "customerTypes");
    if (customerTypes.isEmpty()) {
      throw new IllegalArgumentException("A product accepts at least one customer type.");
    }
    customerTypes = Set.copyOf(customerTypes);
  }

  /** Whether a customer of the given type and profile can open the product. */
  public boolean accepts(CustomerType customerType, CustomerProfile profile) {
    return customerTypes.contains(customerType)
        && (requiredProfile == null || requiredProfile == profile);
  }
}
