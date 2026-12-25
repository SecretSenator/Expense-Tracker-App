package com.aryan.expensetracker.expense.dto;

import java.math.BigDecimal;

/**
 * Per-category spending breakdown entry including percentage share within its currency.
 */
public record CategoryBreakdownItemResponse(
        Long categoryId,
        String categoryName,
        String currency,
        long expenseCount,
        BigDecimal totalAmount,
        BigDecimal sharePercentage) {
}
