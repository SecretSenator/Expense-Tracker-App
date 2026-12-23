package com.aryan.expensetracker.budget.service;

import com.aryan.expensetracker.budget.dto.CreateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.dto.MonthlyBudgetResponse;
import com.aryan.expensetracker.budget.dto.UpdateMonthlyBudgetRequest;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.common.util.MoneyUtils;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import com.aryan.expensetracker.domain.entity.MonthlyBudget.ThresholdCrossed;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages monthly overall and per-category budgets with initial spending reconciliation
 * and {@code @Version}-guarded concurrent updates.
 */
@Service
public class MonthlyBudgetService {

    private static final Logger log = LoggerFactory.getLogger(MonthlyBudgetService.class);

    private final MonthlyBudgetRepository monthlyBudgetRepository;
    private final ExpenseRepository expenseRepository;
    private final UserRepository userRepository;
    private final CategoryService categoryService;
    private final ResourceAccessGuard resourceAccessGuard;
    private final OptimisticLockRetryExecutor optimisticLockRetryExecutor;

    public MonthlyBudgetService(
            MonthlyBudgetRepository monthlyBudgetRepository,
            ExpenseRepository expenseRepository,
            UserRepository userRepository,
            CategoryService categoryService,
            ResourceAccessGuard resourceAccessGuard,
            OptimisticLockRetryExecutor optimisticLockRetryExecutor) {
        this.monthlyBudgetRepository = monthlyBudgetRepository;
        this.expenseRepository = expenseRepository;
        this.userRepository = userRepository;
        this.categoryService = categoryService;
        this.resourceAccessGuard = resourceAccessGuard;
        this.optimisticLockRetryExecutor = optimisticLockRetryExecutor;
    }

    @Transactional
    public MonthlyBudgetResponse createBudget(CreateMonthlyBudgetRequest request, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        String currency = MoneyUtils.requireValidCurrency(request.currency());

        User user = userRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User " + principal.getId() + " not found"));

        Category category = request.categoryId() != null
                ? categoryService.requireAccessibleActiveCategory(request.categoryId(), principal)
                : null;
        Long categoryId = category != null ? category.getId() : null;

        Optional<MonthlyBudget> existing = categoryId == null
                ? monthlyBudgetRepository.findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(
                        principal.getId(), request.year(), request.month())
                : monthlyBudgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(
                        principal.getId(), categoryId, request.year(), request.month());
        if (existing.isPresent()) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "A monthly budget already exists for this scope and period.");
        }

        YearMonth period = YearMonth.of(request.year(), request.month());
        LocalDate startDate = period.atDay(1);
        LocalDate endDate = period.atEndOfMonth();

        List<String> existingCurrencies = expenseRepository.findDistinctCurrenciesForScope(
                principal.getId(), categoryId, startDate, endDate);
        for (String existingCurrency : existingCurrencies) {
            if (!Objects.equals(existingCurrency, currency)) {
                throw new BusinessValidationException(
                        "Existing active expenses in " + period + " use currency " + existingCurrency
                                + ", which does not match budget currency " + currency + ".");
            }
        }

        MonthlyBudget budget = new MonthlyBudget(
                user,
                category,
                request.year(),
                request.month(),
                request.limitAmount(),
                currency);

        BigDecimal existingSpent = expenseRepository.sumActiveAmountForScope(
                principal.getId(), categoryId, startDate, endDate);
        if (existingSpent != null && existingSpent.signum() > 0) {
            ThresholdCrossed threshold = budget.recordSpending(existingSpent);
            if (threshold != ThresholdCrossed.NONE) {
                log.info("New budget initialized past threshold {}: userId={}, period={}",
                        threshold, principal.getId(), period);
            }
        }

        try {
            MonthlyBudget saved = monthlyBudgetRepository.saveAndFlush(budget);
            return MonthlyBudgetResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "A monthly budget already exists for this scope and period.");
        }
    }

    @Transactional(readOnly = true)
    public List<MonthlyBudgetResponse> listBudgets(Integer year, Integer month, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        if (year != null && (year < 1970 || year > 2100)) {
            throw new BusinessValidationException("year must be between 1970 and 2100.");
        }
        if (month != null && (month < 1 || month > 12)) {
            throw new BusinessValidationException("month must be between 1 and 12.");
        }
        return monthlyBudgetRepository.findForUser(principal.getId(), year, month).stream()
                .map(MonthlyBudgetResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public MonthlyBudgetResponse getBudget(Long budgetId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        MonthlyBudget budget = monthlyBudgetRepository.findWithDetailsById(budgetId)
                .orElseThrow(() -> new ResourceNotFoundException("Monthly budget " + budgetId + " not found"));
        resourceAccessGuard.assertOwner(budget.getUser().getId(), principal, "monthly budget");
        return MonthlyBudgetResponse.from(budget);
    }

    public MonthlyBudgetResponse updateBudgetLimit(
            Long budgetId,
            UpdateMonthlyBudgetRequest request,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        return optimisticLockRetryExecutor.executeInTransaction(() -> {
            MonthlyBudget budget = monthlyBudgetRepository.findWithDetailsById(budgetId)
                    .orElseThrow(() -> new ResourceNotFoundException("Monthly budget " + budgetId + " not found"));
            resourceAccessGuard.assertOwner(budget.getUser().getId(), principal, "monthly budget");

            if (request.version() != null && !Objects.equals(request.version(), budget.getVersion())) {
                throw new ConflictException(
                        ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                        "Monthly budget was modified concurrently. Please reload and retry.");
            }

            budget.updateLimit(request.limitAmount());
            MonthlyBudget saved = monthlyBudgetRepository.saveAndFlush(budget);
            return MonthlyBudgetResponse.from(saved);
        });
    }

    @Transactional
    public void deleteBudget(Long budgetId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        MonthlyBudget budget = monthlyBudgetRepository.findWithDetailsById(budgetId)
                .orElseThrow(() -> new ResourceNotFoundException("Monthly budget " + budgetId + " not found"));
        resourceAccessGuard.assertOwner(budget.getUser().getId(), principal, "monthly budget");
        monthlyBudgetRepository.delete(budget);
        monthlyBudgetRepository.flush();
    }

    private static UserPrincipal requirePrincipal(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return currentUser;
    }
}
