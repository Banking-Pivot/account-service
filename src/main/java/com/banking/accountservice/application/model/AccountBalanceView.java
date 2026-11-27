package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.enums.AccountProduct;
import com.banking.accountservice.domain.model.enums.AccountStatus;
import com.banking.accountservice.domain.model.enums.CurrencyCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Balance with the usage of the current business month.
 *
 * @param operationDayOfMonth fixed term only
 * @param nextOperationDate fixed term only; next business date that accepts a movement
 */
public record AccountBalanceView(
    UUID accountId,
    AccountProduct product,
    CurrencyCode currency,
    BigDecimal balance,
    AccountStatus status,
    Instant asOf,
    MonthlyUsageView usage,
    BigDecimal monthlyMaintenanceFee,
    Integer operationDayOfMonth,
    LocalDate nextOperationDate) {}
