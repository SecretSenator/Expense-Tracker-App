package com.aryan.expensetracker.budget.service;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import com.aryan.expensetracker.domain.entity.MonthlyBudget.ThresholdCrossed;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Synchronizes overall and per-category {@link MonthlyBudget#getSpentAmount()} inside an active
 * expense transaction while enforcing currency consistency and deterministic lock ordering.
 */
@Component
public class BudgetSpendingTracker {

    private static final Logger log = LoggerFactory.getLogger(BudgetSpendingTracker.class);

    private record BudgetScope(Long categoryId, int year, int month) {
    }

    private final MonthlyBudgetRepository monthlyBudgetRepository;

    public BudgetSpendingTracker(MonthlyBudgetRepository monthlyBudgetRepository) {
        this.monthlyBudgetRepository = monthlyBudgetRepository;
    }

    public void applyExpenseCreated(
            Long userId,
            Long categoryId,
            int year,
            int month,
            BigDecimal amount,
            String currency) {
        List<MonthlyBudget> budgets = loadMatchingBudgetsSorted(
                userId,
                List.of(new BudgetScope(null, year, month), new BudgetScope(categoryId, year, month)));

        for (MonthlyBudget budget : budgets) {
            assertMatchingCurrency(budget, currency);
            ThresholdCrossed threshold = budget.recordSpending(amount);
            monthlyBudgetRepository.saveAndFlush(budget);
            logIfThresholdCrossed(budget, threshold);
        }
    }

    public void applyExpenseUpdated(
            Long userId,
            Long oldCategoryId,
            int oldYear,
            int oldMonth,
            BigDecimal oldAmount,
            Long newCategoryId,
            int newYear,
            int newMonth,
            BigDecimal newAmount,
            String newCurrency) {
        List<MonthlyBudget> budgets = loadMatchingBudgetsSorted(
                userId,
                List.of(
                        new BudgetScope(null, oldYear, oldMonth),
                        new BudgetScope(oldCategoryId, oldYear, oldMonth),
                        new BudgetScope(null, newYear, newMonth),
                        new BudgetScope(newCategoryId, newYear, newMonth)));

        for (MonthlyBudget budget : budgets) {
            boolean matchesOld = matchesScope(budget, oldCategoryId, oldYear, oldMonth);
            boolean matchesNew = matchesScope(budget, newCategoryId, newYear, newMonth);

            if (matchesNew) {
                assertMatchingCurrency(budget, newCurrency);
            }

            if (matchesOld && matchesNew) {
                int diffComparison = newAmount.compareTo(oldAmount);
                if (diffComparison > 0) {
                    ThresholdCrossed threshold = budget.recordSpending(newAmount.subtract(oldAmount));
                    monthlyBudgetRepository.saveAndFlush(budget);
                    logIfThresholdCrossed(budget, threshold);
                } else if (diffComparison < 0) {
                    budget.reverseSpending(oldAmount.subtract(newAmount));
                    monthlyBudgetRepository.saveAndFlush(budget);
                }
            } else if (matchesOld) {
                budget.reverseSpending(oldAmount);
                monthlyBudgetRepository.saveAndFlush(budget);
            } else if (matchesNew) {
                ThresholdCrossed threshold = budget.recordSpending(newAmount);
                monthlyBudgetRepository.saveAndFlush(budget);
                logIfThresholdCrossed(budget, threshold);
            }
        }
    }

    public void applyExpenseDeleted(
            Long userId,
            Long categoryId,
            int year,
            int month,
            BigDecimal amount) {
        List<MonthlyBudget> budgets = loadMatchingBudgetsSorted(
                userId,
                List.of(new BudgetScope(null, year, month), new BudgetScope(categoryId, year, month)));

        for (MonthlyBudget budget : budgets) {
            budget.reverseSpending(amount);
            monthlyBudgetRepository.saveAndFlush(budget);
        }
    }

    private List<MonthlyBudget> loadMatchingBudgetsSorted(Long userId, List<BudgetScope> scopes) {
        Map<Long, MonthlyBudget> uniqueById = new LinkedHashMap<>();
        for (BudgetScope scope : scopes) {
            if (scope.categoryId() == null) {
                monthlyBudgetRepository
                        .findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(userId, scope.year(), scope.month())
                        .ifPresent(budget -> uniqueById.put(budget.getId(), budget));
            } else {
                monthlyBudgetRepository
                        .findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(
                                userId, scope.categoryId(), scope.year(), scope.month())
                        .ifPresent(budget -> uniqueById.put(budget.getId(), budget));
            }
        }
        return uniqueById.values().stream()
                .sorted(Comparator.comparing(MonthlyBudget::getId))
                .toList();
    }

    private static boolean matchesScope(MonthlyBudget budget, Long categoryId, int year, int month) {
        if (!Objects.equals(budget.getBudgetYear(), year) || !Objects.equals(budget.getBudgetMonth(), month)) {
            return false;
        }
        if (budget.getCategory() == null) {
            return true;
        }
        return Objects.equals(budget.getCategory().getId(), categoryId);
    }

    private static void assertMatchingCurrency(MonthlyBudget budget, String expenseCurrency) {
        if (!Objects.equals(budget.getCurrency(), expenseCurrency)) {
            throw new BusinessValidationException(
                    "Expense currency " + expenseCurrency
                            + " does not match monthly budget currency " + budget.getCurrency()
                            + " for " + budget.getBudgetYear() + "-" + String.format("%02d", budget.getBudgetMonth())
                            + ".");
        }
    }

    private static void logIfThresholdCrossed(MonthlyBudget budget, ThresholdCrossed threshold) {
        if (threshold != ThresholdCrossed.NONE) {
            log.info("Monthly budget threshold crossed: budgetId={}, userId={}, threshold={}, utilization={}%",
                    budget.getId(),
                    budget.getUser().getId(),
                    threshold,
                    budget.utilizationPercentage());
        }
    }
}
