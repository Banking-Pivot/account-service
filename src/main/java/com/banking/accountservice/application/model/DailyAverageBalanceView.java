package com.banking.accountservice.application.model;

import com.banking.accountservice.domain.model.enums.CurrencyCode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;

/**
 * Average daily balance of a month.
 *
 * @param requiredMinimum VIP savings only
 * @param meetsRequirement VIP savings only
 */
public record DailyAverageBalanceView(
    UUID accountId,
    CurrencyCode currency,
    YearMonth period,
    LocalDate fromDate,
    LocalDate toDate,
    int daysCounted,
    BigDecimal average,
    BigDecimal requiredMinimum,
    Boolean meetsRequirement) {}
