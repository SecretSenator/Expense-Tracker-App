package com.aryan.expensetracker.expense.dto;

import java.math.BigDecimal;

/**
 * JPQL projection row for currency-grouped monthly expense aggregations.
 */
public record CurrencySpendingProjection(
        String currency,
        long expenseCount,
        BigDecimal totalAmount,
        BigDecimal minAmount,
        BigDecimal maxAmount) {
}
