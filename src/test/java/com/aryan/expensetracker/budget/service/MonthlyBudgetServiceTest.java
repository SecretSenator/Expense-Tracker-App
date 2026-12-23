package com.aryan.expensetracker.budget.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.budget.dto.CreateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.dto.MonthlyBudgetResponse;
import com.aryan.expensetracker.budget.dto.UpdateMonthlyBudgetRequest;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockProperties;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class MonthlyBudgetServiceTest {

    private MonthlyBudgetRepository budgetRepository;
    private ExpenseRepository expenseRepository;
    private UserRepository userRepository;
    private CategoryService categoryService;
    private MonthlyBudgetService budgetService;

    private User user1;
    private User user2;
    private UserPrincipal user1Principal;
    private Category foodCategory;

    @BeforeEach
    void setUp() {
        budgetRepository = mock(MonthlyBudgetRepository.class);
        expenseRepository = mock(ExpenseRepository.class);
        userRepository = mock(UserRepository.class);
        categoryService = mock(CategoryService.class);

        TransactionOperations directTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        OptimisticLockRetryExecutor retryExecutor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(3, 0, 0), directTx, directTx);

        budgetService = new MonthlyBudgetService(
                budgetRepository,
                expenseRepository,
                userRepository,
                categoryService,
                new ResourceAccessGuard(),
                retryExecutor);

        user1 = new User("u1@example.com", "hash", "User One", Role.ROLE_USER);
        ReflectionTestUtils.setField(user1, "id", 1L);
        user1Principal = UserPrincipal.fromUser(user1);

        user2 = new User("u2@example.com", "hash", "User Two", Role.ROLE_USER);
        ReflectionTestUtils.setField(user2, "id", 2L);

        foodCategory = new Category(null, "Food & Dining", "Meals", true);
        ReflectionTestUtils.setField(foodCategory, "id", 10L);
    }

    @Test
    void createBudgetReconcilesExistingExpensesAndRejectsCurrencyMismatch() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(user1));
        when(categoryService.requireAccessibleActiveCategory(10L, user1Principal)).thenReturn(foodCategory);
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(1L, 10L, 2026, 12))
                .thenReturn(Optional.empty());
        when(expenseRepository.findDistinctCurrenciesForScope(
                1L, 10L, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
                .thenReturn(List.of("INR"));
        when(expenseRepository.sumActiveAmountForScope(
                1L, 10L, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
                .thenReturn(new BigDecimal("850.0000"));
        when(budgetRepository.saveAndFlush(any(MonthlyBudget.class))).thenAnswer(inv -> {
            MonthlyBudget saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 100L);
            ReflectionTestUtils.setField(saved, "version", 0L);
            return saved;
        });

        MonthlyBudgetResponse response = budgetService.createBudget(
                new CreateMonthlyBudgetRequest(10L, 2026, 12, new BigDecimal("1000.00"), "inr"),
                user1Principal);

        assertThat(response.id()).isEqualTo(100L);
        assertThat(response.spentAmount()).isEqualByComparingTo("850.0000");
        assertThat(response.remainingAmount()).isEqualByComparingTo("150.0000");
        assertThat(response.utilizationPercentage()).isEqualByComparingTo("85.00");
        assertThat(response.alert80Sent()).isTrue();
        assertThat(response.alert100Sent()).isFalse();

        // Currency mismatch against existing expenses is rejected with 400
        when(budgetRepository.findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(1L, 2026, 12))
                .thenReturn(Optional.empty());
        when(expenseRepository.findDistinctCurrenciesForScope(
                1L, null, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
                .thenReturn(List.of("USD"));

        assertThatThrownBy(() -> budgetService.createBudget(
                new CreateMonthlyBudgetRequest(null, 2026, 12, new BigDecimal("5000.00"), "INR"),
                user1Principal))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void updateLimitRetriesOptimisticLockAndRejectsStaleExplicitVersionOrCrossUserAccess() {
        MonthlyBudget budget = new MonthlyBudget(user1, null, 2026, 12, new BigDecimal("1000.00"), "INR");
        ReflectionTestUtils.setField(budget, "id", 77L);
        ReflectionTestUtils.setField(budget, "version", 2L);

        when(budgetRepository.findWithDetailsById(77L)).thenReturn(Optional.of(budget));

        // Explicit version mismatch fails immediately with 409 OPTIMISTIC_LOCK_CONFLICT
        assertThatThrownBy(() -> budgetService.updateBudgetLimit(
                77L, new UpdateMonthlyBudgetRequest(new BigDecimal("1500.00"), 1L), user1Principal))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getErrorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        // When version is omitted, transient @Version conflict is retried cleanly
        AtomicInteger attempts = new AtomicInteger();
        when(budgetRepository.saveAndFlush(budget)).thenAnswer(inv -> {
            if (attempts.incrementAndGet() == 1) {
                throw new OptimisticLockingFailureException("concurrent spent update");
            }
            return budget;
        });

        MonthlyBudgetResponse updated = budgetService.updateBudgetLimit(
                77L, new UpdateMonthlyBudgetRequest(new BigDecimal("2000.00"), null), user1Principal);
        assertThat(updated.limitAmount()).isEqualByComparingTo("2000.0000");
        assertThat(attempts.get()).isEqualTo(2);

        // Cross-user access is forbidden
        MonthlyBudget otherUserBudget = new MonthlyBudget(user2, null, 2026, 12, new BigDecimal("1000.00"), "INR");
        ReflectionTestUtils.setField(otherUserBudget, "id", 88L);
        when(budgetRepository.findWithDetailsById(88L)).thenReturn(Optional.of(otherUserBudget));

        assertThatThrownBy(() -> budgetService.getBudget(88L, user1Principal))
                .isInstanceOf(ForbiddenException.class);

        // List validates month/year bounds and delegates cleanly
        assertThatThrownBy(() -> budgetService.listBudgets(2026, 13, user1Principal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> budgetService.listBudgets(1900, 12, user1Principal))
                .isInstanceOf(BusinessValidationException.class);
        when(budgetRepository.findForUser(1L, 2026, 12)).thenReturn(List.of(budget));
        assertThat(budgetService.listBudgets(2026, 12, user1Principal)).hasSize(1);

        // Owner can delete own budget
        budgetService.deleteBudget(77L, user1Principal);
    }
}
