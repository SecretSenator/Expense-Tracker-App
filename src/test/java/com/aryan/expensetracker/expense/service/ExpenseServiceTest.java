package com.aryan.expensetracker.expense.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.budget.service.BudgetSpendingTracker;
import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockProperties;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.web.CursorPageResponse;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.IdempotencyRecordRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.ExpenseCursor;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.UpdateExpenseRequest;
import com.aryan.expensetracker.idempotency.IdempotencyCache;
import com.aryan.expensetracker.idempotency.IdempotencyProperties;
import com.aryan.expensetracker.idempotency.IdempotencyService;
import com.aryan.expensetracker.idempotency.IdempotencyService.IdempotentResult;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class ExpenseServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-22T12:00:00Z");

    private ExpenseRepository expenseRepository;
    private UserRepository userRepository;
    private MonthlyBudgetRepository budgetRepository;
    private CategoryService categoryService;
    private ExpenseSummaryCache expenseSummaryCache;
    private ExpenseService expenseService;

    private User user1;
    private User user2;
    private UserPrincipal user1Principal;
    private Category foodCategory;
    private Category travelCategory;

    @BeforeEach
    void setUp() {
        expenseRepository = mock(ExpenseRepository.class);
        userRepository = mock(UserRepository.class);
        budgetRepository = mock(MonthlyBudgetRepository.class);
        categoryService = mock(CategoryService.class);
        IdempotencyRecordRepository idempotencyRecordRepository = mock(IdempotencyRecordRepository.class);
        IdempotencyCache idempotencyCache = mock(IdempotencyCache.class);

        TransactionOperations directTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        OptimisticLockRetryExecutor retryExecutor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(3, 0, 0), directTx, directTx);

        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        IdempotencyService idempotencyService = new IdempotencyService(
                idempotencyRecordRepository,
                userRepository,
                idempotencyCache,
                retryExecutor,
                objectMapper,
                new IdempotencyProperties(Duration.ofHours(24), Duration.ofMillis(50), Duration.ofSeconds(10)),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        expenseSummaryCache = mock(ExpenseSummaryCache.class);
        BudgetSpendingTracker tracker = new BudgetSpendingTracker(budgetRepository);
        expenseService = new ExpenseService(
                expenseRepository,
                userRepository,
                categoryService,
                tracker,
                idempotencyService,
                retryExecutor,
                new ResourceAccessGuard(),
                expenseSummaryCache,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        user1 = new User("u1@example.com", "hash", "User One", Role.ROLE_USER);
        ReflectionTestUtils.setField(user1, "id", 1L);
        user1Principal = UserPrincipal.fromUser(user1);

        user2 = new User("u2@example.com", "hash", "User Two", Role.ROLE_USER);
        ReflectionTestUtils.setField(user2, "id", 2L);

        foodCategory = new Category(null, "Food & Dining", "Meals", true);
        ReflectionTestUtils.setField(foodCategory, "id", 10L);

        travelCategory = new Category(null, "Travel", "Trips", true);
        ReflectionTestUtils.setField(travelCategory, "id", 11L);
    }

    @Test
    void createsExpenseUpdatesOverallAndCategoryBudgetsAndRejectsCurrencyMismatch() {
        MonthlyBudget overallBudget = new MonthlyBudget(
                user1, null, 2026, 12, new BigDecimal("5000.00"), "INR");
        ReflectionTestUtils.setField(overallBudget, "id", 100L);
        MonthlyBudget foodBudget = new MonthlyBudget(
                user1, foodCategory, 2026, 12, new BigDecimal("1000.00"), "INR");
        ReflectionTestUtils.setField(foodBudget, "id", 101L);

        when(userRepository.findById(1L)).thenReturn(Optional.of(user1));
        when(categoryService.requireAccessibleActiveCategory(10L, user1Principal)).thenReturn(foodCategory);
        when(expenseRepository.saveAndFlush(any(Expense.class))).thenAnswer(inv -> {
            Expense saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 500L);
            ReflectionTestUtils.setField(saved, "version", 0L);
            return saved;
        });
        when(budgetRepository.findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(1L, 2026, 12))
                .thenReturn(Optional.of(overallBudget));
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(1L, 10L, 2026, 12))
                .thenReturn(Optional.of(foodBudget));
        when(budgetRepository.saveAndFlush(any(MonthlyBudget.class))).thenAnswer(inv -> inv.getArgument(0));

        IdempotentResult<ExpenseResponse> result = expenseService.createExpense(
                new CreateExpenseRequest(
                        10L,
                        new BigDecimal("850.00"),
                        "inr",
                        "Team dinner",
                        "Bistro",
                        LocalDate.of(2026, 12, 22),
                        PaymentMethod.CARD),
                null,
                user1Principal);

        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(result.body().id()).isEqualTo(500L);
        assertThat(result.body().currency()).isEqualTo("INR");
        assertThat(overallBudget.getSpentAmount()).isEqualByComparingTo("850.0000");
        assertThat(foodBudget.getSpentAmount()).isEqualByComparingTo("850.0000");
        assertThat(foodBudget.isAlert80Sent()).isTrue();
        verify(expenseSummaryCache).evictForUserMonth(1L, YearMonth.of(2026, 12));

        // Currency mismatch against existing budget fails with 400 BusinessValidationException
        assertThatThrownBy(() -> expenseService.createExpense(
                new CreateExpenseRequest(
                        10L,
                        new BigDecimal("20.00"),
                        "USD",
                        "Coffee",
                        null,
                        LocalDate.of(2026, 12, 22),
                        PaymentMethod.CARD),
                null,
                user1Principal))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void updateExpenseAdjustsSharedAndTransitionedBudgetsAndSoftDeletesCleanly() {
        MonthlyBudget decOverall = new MonthlyBudget(
                user1, null, 2026, 12, new BigDecimal("5000.00"), "INR");
        ReflectionTestUtils.setField(decOverall, "id", 1L);
        decOverall.recordSpending(new BigDecimal("200.00"));

        MonthlyBudget decFood = new MonthlyBudget(
                user1, foodCategory, 2026, 12, new BigDecimal("1000.00"), "INR");
        ReflectionTestUtils.setField(decFood, "id", 2L);
        decFood.recordSpending(new BigDecimal("200.00"));

        MonthlyBudget decTravel = new MonthlyBudget(
                user1, travelCategory, 2026, 12, new BigDecimal("2000.00"), "INR");
        ReflectionTestUtils.setField(decTravel, "id", 3L);

        Expense existing = new Expense(
                user1, foodCategory, new BigDecimal("200.00"), "INR",
                "Lunch", "Cafe", LocalDate.of(2026, 12, 20), PaymentMethod.UPI);
        ReflectionTestUtils.setField(existing, "id", 50L);
        ReflectionTestUtils.setField(existing, "version", 1L);

        when(expenseRepository.findWithDetailsById(50L)).thenReturn(Optional.of(existing));
        when(categoryService.requireAccessibleActiveCategory(11L, user1Principal)).thenReturn(travelCategory);
        when(expenseRepository.saveAndFlush(any(Expense.class))).thenAnswer(inv -> inv.getArgument(0));
        when(budgetRepository.findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(1L, 2026, 12))
                .thenReturn(Optional.of(decOverall));
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(1L, 10L, 2026, 12))
                .thenReturn(Optional.of(decFood));
        when(budgetRepository.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(1L, 11L, 2026, 12))
                .thenReturn(Optional.of(decTravel));
        when(budgetRepository.saveAndFlush(any(MonthlyBudget.class))).thenAnswer(inv -> inv.getArgument(0));

        // Explicit stale version fails with 409 OPTIMISTIC_LOCK_CONFLICT
        assertThatThrownBy(() -> expenseService.updateExpense(
                50L,
                new UpdateExpenseRequest(
                        11L, new BigDecimal("350.00"), "INR", "Cab", "Uber",
                        LocalDate.of(2026, 12, 20), PaymentMethod.UPI, 0L),
                user1Principal))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getErrorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        // Moving 200 -> 350 from Food to Travel in same month adjusts decOverall (+150), decFood (-200), decTravel (+350)
        ExpenseResponse updated = expenseService.updateExpense(
                50L,
                new UpdateExpenseRequest(
                        11L, new BigDecimal("350.00"), "INR", "Flight cab", "Uber",
                        LocalDate.of(2026, 12, 20), PaymentMethod.CARD, 1L),
                user1Principal);

        assertThat(updated.categoryId()).isEqualTo(11L);
        assertThat(updated.amount()).isEqualByComparingTo("350.0000");
        assertThat(decOverall.getSpentAmount()).isEqualByComparingTo("350.0000");
        assertThat(decFood.getSpentAmount()).isEqualByComparingTo("0.0000");
        assertThat(decTravel.getSpentAmount()).isEqualByComparingTo("350.0000");

        // Soft delete reverses spending from decOverall and decTravel
        expenseService.deleteExpense(50L, user1Principal);
        assertThat(existing.isDeleted()).isTrue();
        assertThat(existing.getDeletedAt()).isEqualTo(FIXED_NOW);
        assertThat(decOverall.getSpentAmount()).isEqualByComparingTo("0.0000");
        assertThat(decTravel.getSpentAmount()).isEqualByComparingTo("0.0000");
        verify(expenseRepository, times(2)).saveAndFlush(existing);

        // Reading soft-deleted expense throws 404, while cross-user access throws 403
        assertThatThrownBy(() -> expenseService.getExpense(50L, user1Principal))
                .isInstanceOf(ResourceNotFoundException.class);

        Expense otherExpense = new Expense(
                user2, foodCategory, new BigDecimal("100.00"), "INR",
                "Other", null, LocalDate.of(2026, 12, 21), PaymentMethod.CASH);
        ReflectionTestUtils.setField(otherExpense, "id", 99L);
        when(expenseRepository.findWithDetailsById(99L)).thenReturn(Optional.of(otherExpense));
        assertThatThrownBy(() -> expenseService.getExpense(99L, user1Principal))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsExpensesWithNormalizedSortAllowlistAndRejectsInvalidFiltersOrSort() {
        Expense e1 = new Expense(
                user1, foodCategory, new BigDecimal("180.00"), "INR",
                "Dinner", "Bistro", LocalDate.of(2026, 12, 22), PaymentMethod.CARD);
        ReflectionTestUtils.setField(e1, "id", 10L);

        when(expenseRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(e1)));

        ExpenseFilterCriteria filter = new ExpenseFilterCriteria(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                10L, new BigDecimal("50"), new BigDecimal("500"),
                "dinner", PaymentMethod.CARD, "inr");

        Page<ExpenseResponse> page = expenseService.listExpenses(
                filter,
                PageRequest.of(0, 20, Sort.by(Sort.Order.asc("categoryName"))),
                user1Principal);

        assertThat(page.getContent()).hasSize(1);
        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(expenseRepository).findAll(any(Specification.class), pageableCaptor.capture());
        Sort capturedSort = pageableCaptor.getValue().getSort();
        assertThat(capturedSort.getOrderFor("category.name")).isNotNull();
        assertThat(capturedSort.getOrderFor("id")).isNotNull();

        assertThatThrownBy(() -> expenseService.listExpenses(
                ExpenseFilterCriteria.empty(),
                PageRequest.of(0, 20, Sort.by("passwordHash")),
                user1Principal))
                .isInstanceOf(BusinessValidationException.class);

        assertThatThrownBy(() -> expenseService.listExpenses(
                new ExpenseFilterCriteria(
                        LocalDate.of(2026, 12, 31), LocalDate.of(2026, 12, 1),
                        null, null, null, null, null, null),
                PageRequest.of(0, 20),
                user1Principal))
                .isInstanceOf(BusinessValidationException.class);

        assertThatThrownBy(() -> expenseService.listExpenses(
                new ExpenseFilterCriteria(
                        null, null, null,
                        new BigDecimal("500"), new BigDecimal("100"),
                        null, null, null),
                PageRequest.of(0, 20),
                user1Principal))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsExpensesFeedWithNextCursorAndTerminalPage() {
        ExpenseResponse item1 = new ExpenseResponse(
                30L, 1L, 10L, "Food & Dining", new BigDecimal("300.0000"),
                "INR", "Dinner", "Cafe", LocalDate.of(2026, 12, 22),
                PaymentMethod.UPI, 0L, FIXED_NOW, FIXED_NOW, "u1", "u1");
        ExpenseResponse item2 = new ExpenseResponse(
                29L, 1L, 10L, "Food & Dining", new BigDecimal("200.0000"),
                "INR", "Lunch", "Cafe", LocalDate.of(2026, 12, 21),
                PaymentMethod.UPI, 0L, FIXED_NOW, FIXED_NOW, "u1", "u1");
        ExpenseResponse item3 = new ExpenseResponse(
                28L, 1L, 10L, "Food & Dining", new BigDecimal("100.0000"),
                "INR", "Coffee", "Cafe", LocalDate.of(2026, 12, 21),
                PaymentMethod.CASH, 0L, FIXED_NOW, FIXED_NOW, "u1", "u1");

        // Returning size + 1 (3 items for size=2) sets hasNext=true and nextCursor for item2
        when(expenseRepository.findFeed(any(Specification.class), anyInt()))
                .thenReturn(List.of(item1, item2, item3))
                .thenReturn(List.of(item3));

        CursorPageResponse<ExpenseResponse> page1 = expenseService.listExpensesFeed(
                ExpenseFilterCriteria.empty(), null, 2, user1Principal);

        assertThat(page1.items()).containsExactly(item1, item2);
        assertThat(page1.hasNext()).isTrue();
        assertThat(page1.size()).isEqualTo(2);
        assertThat(ExpenseCursor.decode(page1.nextCursor()))
                .isEqualTo(new ExpenseCursor(LocalDate.of(2026, 12, 21), 29L));

        CursorPageResponse<ExpenseResponse> page2 = expenseService.listExpensesFeed(
                ExpenseFilterCriteria.empty(), page1.nextCursor(), 2, user1Principal);

        assertThat(page2.items()).containsExactly(item3);
        assertThat(page2.hasNext()).isFalse();
        assertThat(page2.nextCursor()).isNull();
        assertThat(page2.size()).isEqualTo(1);

        assertThatThrownBy(() -> expenseService.listExpensesFeed(
                ExpenseFilterCriteria.empty(), null, 101, user1Principal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> expenseService.listExpensesFeed(
                ExpenseFilterCriteria.empty(), "bad-cursor", 20, user1Principal))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void evictsBothOldAndNewMonthCachesWhenUpdateChangesExpenseMonth() {
        Expense existing = new Expense(
                user1, foodCategory, new BigDecimal("200.00"), "INR",
                "Lunch", "Cafe", LocalDate.of(2026, 11, 28), PaymentMethod.UPI);
        ReflectionTestUtils.setField(existing, "id", 75L);
        ReflectionTestUtils.setField(existing, "version", 0L);

        when(expenseRepository.findWithDetailsById(75L)).thenReturn(Optional.of(existing));
        when(categoryService.requireAccessibleActiveCategory(10L, user1Principal)).thenReturn(foodCategory);
        when(expenseRepository.saveAndFlush(any(Expense.class))).thenAnswer(inv -> inv.getArgument(0));

        expenseService.updateExpense(
                75L,
                new UpdateExpenseRequest(
                        10L, new BigDecimal("250.00"), "INR", "Moved lunch", "Cafe",
                        LocalDate.of(2026, 12, 5), PaymentMethod.CARD, 0L),
                user1Principal);

        verify(expenseSummaryCache).evictForUserMonth(1L, YearMonth.of(2026, 11));
        verify(expenseSummaryCache).evictForUserMonth(1L, YearMonth.of(2026, 12));

        expenseService.deleteExpense(75L, user1Principal);
        verify(expenseSummaryCache, times(2)).evictForUserMonth(1L, YearMonth.of(2026, 12));
        verify(expenseSummaryCache, never()).evictAllForUser(any());
    }
}
