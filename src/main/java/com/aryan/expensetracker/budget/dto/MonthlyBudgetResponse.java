package com.aryan.expensetracker.budget.dto;

import com.aryan.expensetracker.common.util.MoneyUtils;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Monthly budget snapshot including computed remaining allowance and utilization percentage.
 */
public record MonthlyBudgetResponse(
        Long id,
        Long userId,
        Long categoryId,
        String categoryName,
        int year,
        int month,
        BigDecimal limitAmount,
        BigDecimal spentAmount,
        BigDecimal remainingAmount,
        BigDecimal utilizationPercentage,
        String currency,
        boolean alert80Sent,
        boolean alert100Sent,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

    public static MonthlyBudgetResponse from(MonthlyBudget budget) {
        BigDecimal remaining = MoneyUtils.normalize(budget.getLimitAmount().subtract(budget.getSpentAmount()));
        return new MonthlyBudgetResponse(
                budget.getId(),
                budget.getUser().getId(),
                budget.getCategory() != null ? budget.getCategory().getId() : null,
                budget.getCategory() != null ? budget.getCategory().getName() : null,
                budget.getBudgetYear(),
                budget.getBudgetMonth(),
                budget.getLimitAmount(),
                budget.getSpentAmount(),
                remaining,
                budget.utilizationPercentage(),
                budget.getCurrency(),
                budget.isAlert80Sent(),
                budget.isAlert100Sent(),
                budget.getVersion(),
                budget.getCreatedAt(),
                budget.getUpdatedAt());
    }
}
