package com.banking.accountservice.infrastructure.adapter.out.postgres;

import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.AccountStatus;
import com.banking.accountservice.domain.model.enums.AccountType;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import com.banking.accountservice.domain.model.enums.CustomerProfile;
import com.banking.accountservice.domain.model.enums.CustomerType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Row of {@code accounts}. Enums are stored by name. {@code version} is managed by the domain and
 * written with a conditional UPDATE, not by Spring Data's optimistic locking.
 *
 * @param usageMonth first day of the business month of the monthly counter
 */
@Table("accounts")
public record AccountRow(
    @Id UUID id,
    UUID primaryHolderId,
    CustomerType customerType,
    CustomerProfile customerProfile,
    AccountType accountType,
    AccountProduct product,
    CurrencyCode currency,
    BigDecimal balance,
    AccountStatus status,
    LocalDate usageMonth,
    int usageMovements,
    long movementSequence,
    Instant openedAt,
    Instant updatedAt,
    Instant closedAt,
    long version) {}
