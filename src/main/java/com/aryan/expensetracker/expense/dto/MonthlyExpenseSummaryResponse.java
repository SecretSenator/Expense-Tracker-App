package com.aryan.expensetracker.expense.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Monthly spending summary grouped by currency to preserve financial accuracy.
 */
public record MonthlyExpenseSummaryResponse(
        int year,
        int month,
        LocalDate startDate,
        LocalDate endDate,
        long totalCount,
        List<CurrencySummaryResponse> byCurrency) {
}
