package com.aryan.expensetracker.expense.dto;

import java.math.BigDecimal;

/**
 * JPQL projection row for category-and-currency-grouped spending aggregations.
 */
public record CategorySpendingProjection(
        Long categoryId,
        String categoryName,
        String currency,
        long expenseCount,
        BigDecimal totalAmount) {
}
