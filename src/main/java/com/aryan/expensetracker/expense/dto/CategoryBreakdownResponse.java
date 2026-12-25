package com.aryan.expensetracker.expense.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Category-by-category spending breakdown across a resolved date window.
 */
public record CategoryBreakdownResponse(
        LocalDate startDate,
        LocalDate endDate,
        long totalCount,
        List<CategoryBreakdownItemResponse> categories) {
}
