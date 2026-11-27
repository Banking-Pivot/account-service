package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.util.Objects;
import java.util.UUID;

/**
 * What Account Service needs from a Customer Service record.
 *
 * @param documentType type code of the identity document of the customer, for example DNI
 * @param documentNumber number of the identity document of the customer
 */
public record CustomerSnapshot(
    UUID id,
    CustomerType type,
    CustomerProfile profile,
    boolean active,
    String documentType,
    String documentNumber) {

  /** Requires the ID, the type, the profile and the identity document of the customer. */
  public CustomerSnapshot {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(profile, "profile");
    Objects.requireNonNull(documentType, "documentType");
    Objects.requireNonNull(documentNumber, "documentNumber");
  }
}
