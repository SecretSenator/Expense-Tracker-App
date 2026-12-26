package com.aryan.expensetracker.cache;

import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.function.Supplier;

/**
 * Cache-aside boundary for pre-aggregated user spending analytics with deterministic
 * month-scoped invalidation and stampede protection.
 */
public interface ExpenseSummaryCache {

    MonthlyExpenseSummaryResponse getOrLoadMonthlySummary(
            Long userId,
            YearMonth period,
            String currency,
            Supplier<MonthlyExpenseSummaryResponse> loader);

    CategoryBreakdownResponse getOrLoadCategoryBreakdown(
            Long userId,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            Supplier<CategoryBreakdownResponse> loader);

    void evictForUserMonth(Long userId, YearMonth period);

    void evictAllForUser(Long userId);
}
