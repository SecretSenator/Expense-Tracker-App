package com.aryan.expensetracker.expense.dto;

import java.math.BigDecimal;

/**
 * Aggregated monthly expense metrics for a single ISO-4217 currency.
 */
public record CurrencySummaryResponse(
        String currency,
        long expenseCount,
        BigDecimal totalAmount,
        BigDecimal averageAmount,
        BigDecimal minAmount,
        BigDecimal maxAmount) {
}
