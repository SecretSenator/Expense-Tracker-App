package com.aryan.expensetracker.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.budget.service.BudgetSpendingTracker;
import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockProperties;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.IdempotencyRecord;
import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.IdempotencyRecordRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.service.ExpenseService;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Multi-threaded concurrency verification using {@link ExecutorService} and {@link CountDownLatch}
 * simulating MVCC snapshot reads, {@code @Version} optimistic lock CAS collisions, and
 * {@code UNIQUE (user_id, idempotency_key)} race recovery.
 */
class Day3ConcurrencyTest {

    @Test
    void concurrentExpensesConvergeBudgetSpentAmountWithoutLostUpdates() throws Exception {
        ConcurrentMvccHarness harness = new ConcurrentMvccHarness(15, true);
        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            List<Future<ExpenseResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    IdempotentResult<ExpenseResponse> result = harness.expenseService.createExpense(
                            new CreateExpenseRequest(
                                    harness.foodCategory.getId(),
                                    new BigDecimal("100.00"),
                                    "INR",
                                    "Concurrent meal #" + idx,
                                    "Cafe",
                                    LocalDate.of(2026, 12, 22),
                                    PaymentMethod.UPI),
                            null,
                            harness.userPrincipal);
                    return result.body();
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Long> createdIds = new ArrayList<>();
            for (Future<ExpenseResponse> future : futures) {
                createdIds.add(future.get(10, TimeUnit.SECONDS).id());
            }

            assertThat(createdIds).hasSize(threadCount).doesNotHaveDuplicates();
            assertThat(harness.committedExpenses).hasSize(threadCount);
            assertThat(harness.optimisticLockCollisions.get()).isPositive();

            MonthlyBudget finalOverall = harness.committedBudgets.get(harness.overallBudgetId);
            MonthlyBudget finalFood = harness.committedBudgets.get(harness.foodBudgetId);
            assertThat(finalOverall.getSpentAmount()).isEqualByComparingTo("1000.0000");
            assertThat(finalOverall.getVersion()).isEqualTo(10L);
            assertThat(finalFood.getSpentAmount()).isEqualByComparingTo("1000.0000");
            assertThat(finalFood.getVersion()).isEqualTo(10L);
            assertThat(finalFood.isAlert80Sent()).isTrue();
            assertThat(finalFood.isAlert100Sent()).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void exhaustedOptimisticLockRetriesSurfaceOptimisticLockingFailure() throws Exception {
        ConcurrentMvccHarness harness = new ConcurrentMvccHarness(2, true);
        int threadCount = 5;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            List<Callable<Throwable>> tasks = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                tasks.add(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        harness.expenseService.createExpense(
                                new CreateExpenseRequest(
                                        harness.foodCategory.getId(),
                                        new BigDecimal("50.00"),
                                        "INR",
                                        "Contended #" + idx,
                                        null,
                                        LocalDate.of(2026, 12, 22),
                                        PaymentMethod.CARD),
                                null,
                                harness.userPrincipal);
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
            }

            List<Future<Throwable>> futures = new ArrayList<>();
            for (Callable<Throwable> task : tasks) {
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Throwable> errors = new ArrayList<>();
            for (Future<Throwable> future : futures) {
                Throwable err = future.get(10, TimeUnit.SECONDS);
                if (err != null) {
                    errors.add(err);
                }
            }

            assertThat(errors).isNotEmpty();
            assertThat(errors).allSatisfy(err -> assertThat(err).isInstanceOf(OptimisticLockingFailureException.class));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateIdempotencyKeysCreateExactlyOneExpenseAndRejectPayloadConflict() throws Exception {
        // Disable Redis cache/lock so all threads race directly into the MySQL UNIQUE constraint backstop
        ConcurrentMvccHarness harness = new ConcurrentMvccHarness(5, false);
        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);

        CreateExpenseRequest request = new CreateExpenseRequest(
                harness.foodCategory.getId(),
                new BigDecimal("250.00"),
                "INR",
                "Idempotent dinner",
                "Bistro",
                LocalDate.of(2026, 12, 22),
                PaymentMethod.CARD);

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            List<Future<IdempotentResult<ExpenseResponse>>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return harness.expenseService.createExpense(request, "idem-concurrent-key", harness.userPrincipal);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<IdempotentResult<ExpenseResponse>> results = new ArrayList<>();
            for (Future<IdempotentResult<ExpenseResponse>> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }

            assertThat(harness.committedExpenses).hasSize(1);
            assertThat(harness.committedBudgets.get(harness.overallBudgetId).getSpentAmount())
                    .isEqualByComparingTo("250.0000");

            Long expectedExpenseId = results.get(0).body().id();
            assertThat(results).allSatisfy(res -> {
                assertThat(res.statusCode()).isEqualTo(201);
                assertThat(res.body().id()).isEqualTo(expectedExpenseId);
            });
            assertThat(results.stream().filter(res -> !res.replayed()).count()).isEqualTo(1);
            assertThat(results.stream().filter(IdempotentResult::replayed).count()).isEqualTo(threadCount - 1);

            // Reusing the same Idempotency-Key with a conflicting payload throws 409 IDEMPOTENCY_CONFLICT
            CreateExpenseRequest conflictingRequest = new CreateExpenseRequest(
                    harness.foodCategory.getId(),
                    new BigDecimal("300.00"),
                    "INR",
                    "Idempotent dinner",
                    "Bistro",
                    LocalDate.of(2026, 12, 22),
                    PaymentMethod.CARD);

            assertThatThrownBy(() -> harness.expenseService.createExpense(
                    conflictingRequest, "idem-concurrent-key", harness.userPrincipal))
                    .isInstanceOf(ConflictException.class)
                    .extracting(ex -> ((ConflictException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Thread-safe in-memory MVCC harness enforcing snapshot isolation, {@code @Version} CAS checks
     * on commit, and atomic rollback on {@link OptimisticLockingFailureException} or
     * {@link DataIntegrityViolationException}.
     */
    private static final class ConcurrentMvccHarness {

        private record TxState(
                Map<Long, MonthlyBudget> budgetSnapshots,
                Map<Long, Long> expectedVersions,
                Map<Long, MonthlyBudget> stagedBudgets,
                List<Expense> stagedExpenses,
                List<IdempotencyRecord> stagedIdempotencyRecords) {
        }

        private final Object commitLock = new Object();
        private final ThreadLocal<TxState> activeTx = new ThreadLocal<>();
        private final AtomicLong expenseIds = new AtomicLong(100);
        private final AtomicLong idempotencyIds = new AtomicLong(1000);
        final AtomicInteger optimisticLockCollisions = new AtomicInteger();

        final Map<Long, Expense> committedExpenses = new ConcurrentHashMap<>();
        final Map<Long, MonthlyBudget> committedBudgets = new ConcurrentHashMap<>();
        final Map<String, IdempotencyRecord> committedIdempotency = new ConcurrentHashMap<>();

        final User user;
        final UserPrincipal userPrincipal;
        final Category foodCategory;
        final Long overallBudgetId = 1L;
        final Long foodBudgetId = 2L;
        final ExpenseService expenseService;

        ConcurrentMvccHarness(int maxOptimisticAttempts, boolean induceContentionPause) {
            user = new User("aryan@example.com", "hash", "Aryan", Role.ROLE_USER);
            ReflectionTestUtils.setField(user, "id", 1L);
            userPrincipal = UserPrincipal.fromUser(user);

            foodCategory = new Category(null, "Food & Dining", "Meals", true);
            ReflectionTestUtils.setField(foodCategory, "id", 10L);

            MonthlyBudget overall = new MonthlyBudget(user, null, 2026, 12, new BigDecimal("5000.00"), "INR");
            ReflectionTestUtils.setField(overall, "id", overallBudgetId);
            ReflectionTestUtils.setField(overall, "version", 0L);
            committedBudgets.put(overallBudgetId, overall);

            MonthlyBudget food = new MonthlyBudget(user, foodCategory, 2026, 12, new BigDecimal("1000.00"), "INR");
            ReflectionTestUtils.setField(food, "id", foodBudgetId);
            ReflectionTestUtils.setField(food, "version", 0L);
            committedBudgets.put(foodBudgetId, food);

            TransactionOperations writeTx = createMvccWriteTx(induceContentionPause);
            TransactionOperations readTx = createMvccReadTx();

            UserRepository userRepo = mock(UserRepository.class);
            when(userRepo.findById(1L)).thenReturn(Optional.of(user));
            when(userRepo.getReferenceById(1L)).thenReturn(user);

            CategoryService catService = mock(CategoryService.class);
            when(catService.requireAccessibleActiveCategory(10L, userPrincipal)).thenReturn(foodCategory);

            ExpenseRepository expenseRepo = mock(ExpenseRepository.class);
            when(expenseRepo.saveAndFlush(any(Expense.class))).thenAnswer(inv -> {
                Expense expense = inv.getArgument(0);
                TxState state = activeTx.get();
                if (expense.getId() == null) {
                    ReflectionTestUtils.setField(expense, "id", expenseIds.incrementAndGet());
                    ReflectionTestUtils.setField(expense, "version", 0L);
                }
                state.stagedExpenses().add(expense);
                return expense;
            });

            MonthlyBudgetRepository budgetRepo = mock(MonthlyBudgetRepository.class);
            when(budgetRepo.findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(1L, 2026, 12))
                    .thenAnswer(inv -> Optional.ofNullable(activeTx.get().budgetSnapshots().get(overallBudgetId)));
            when(budgetRepo.findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(1L, 10L, 2026, 12))
                    .thenAnswer(inv -> Optional.ofNullable(activeTx.get().budgetSnapshots().get(foodBudgetId)));
            when(budgetRepo.saveAndFlush(any(MonthlyBudget.class))).thenAnswer(inv -> {
                MonthlyBudget budget = inv.getArgument(0);
                activeTx.get().stagedBudgets().put(budget.getId(), budget);
                return budget;
            });

            IdempotencyRecordRepository idempotencyRepo = mock(IdempotencyRecordRepository.class);
            when(idempotencyRepo.findByUserIdAndIdempotencyKey(eq(1L), any())).thenAnswer(inv -> {
                String key = inv.getArgument(1);
                return Optional.ofNullable(committedIdempotency.get(1L + ":" + key));
            });
            when(idempotencyRepo.saveAndFlush(any(IdempotencyRecord.class))).thenAnswer(inv -> {
                IdempotencyRecord record = inv.getArgument(0);
                ReflectionTestUtils.setField(record, "id", idempotencyIds.incrementAndGet());
                activeTx.get().stagedIdempotencyRecords().add(record);
                return record;
            });
            when(idempotencyRepo.deleteExpired(anyLong(), any(), any())).thenReturn(0);

            IdempotencyCache noOpCache = new IdempotencyCache() {
                @Override
                public Optional<CachedEntry> get(Long userId, String idempotencyKey) {
                    return Optional.empty();
                }

                @Override
                public void put(Long userId, String idempotencyKey, CachedEntry entry, Duration ttl) {
                }

                @Override
                public void evict(Long userId, String idempotencyKey) {
                }

                @Override
                public boolean tryAcquireLock(Long userId, String idempotencyKey, String lockToken, Duration lease) {
                    return false;
                }

                @Override
                public void releaseLock(Long userId, String idempotencyKey, String lockToken) {
                }
            };

            OptimisticLockRetryExecutor retryExecutor = new OptimisticLockRetryExecutor(
                    new OptimisticLockProperties(maxOptimisticAttempts, 5, 20), writeTx, readTx);

            ObjectMapper objectMapper = new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

            IdempotencyService idempotencyService = new IdempotencyService(
                    idempotencyRepo,
                    userRepo,
                    noOpCache,
                    retryExecutor,
                    objectMapper,
                    new IdempotencyProperties(Duration.ofHours(24), Duration.ofMillis(20), Duration.ofSeconds(10)),
                    Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC));

            ExpenseSummaryCache noOpSummaryCache = new ExpenseSummaryCache() {
                @Override
                public com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse getOrLoadMonthlySummary(
                        Long userId, YearMonth period, String currency,
                        java.util.function.Supplier<com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse> loader) {
                    return loader.get();
                }

                @Override
                public com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse getOrLoadCategoryBreakdown(
                        Long userId, LocalDate startDate, LocalDate endDate, String currency,
                        java.util.function.Supplier<com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse> loader) {
                    return loader.get();
                }

                @Override
                public void evictForUserMonth(Long userId, YearMonth period) {
                }

                @Override
                public void evictAllForUser(Long userId) {
                }
            };

            this.expenseService = new ExpenseService(
                    expenseRepo,
                    userRepo,
                    catService,
                    new BudgetSpendingTracker(budgetRepo),
                    idempotencyService,
                    retryExecutor,
                    new ResourceAccessGuard(),
                    noOpSummaryCache,
                    Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC));
        }

        private TransactionOperations createMvccWriteTx(boolean induceContentionPause) {
            return new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    TxState state = beginSnapshot();
                    activeTx.set(state);
                    try {
                        T result = action.doInTransaction(new SimpleTransactionStatus());
                        if (induceContentionPause) {
                            // Encourage overlapping concurrent threads to read identical snapshot versions before commit
                            try {
                                Thread.sleep(10);
                            } catch (InterruptedException ex) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        commit(state);
                        return result;
                    } finally {
                        activeTx.remove();
                    }
                }
            };
        }

        private TransactionOperations createMvccReadTx() {
            return new TransactionOperations() {
                @Override
                public <T> T execute(TransactionCallback<T> action) {
                    return action.doInTransaction(new SimpleTransactionStatus());
                }
            };
        }

        private TxState beginSnapshot() {
            synchronized (commitLock) {
                Map<Long, MonthlyBudget> snapshots = new LinkedHashMap<>();
                Map<Long, Long> versions = new LinkedHashMap<>();
                for (Map.Entry<Long, MonthlyBudget> entry : committedBudgets.entrySet()) {
                    MonthlyBudget copy = cloneBudget(entry.getValue());
                    snapshots.put(entry.getKey(), copy);
                    versions.put(entry.getKey(), copy.getVersion());
                }
                return new TxState(snapshots, versions, new LinkedHashMap<>(), new ArrayList<>(), new ArrayList<>());
            }
        }

        private void commit(TxState state) {
            synchronized (commitLock) {
                for (IdempotencyRecord record : state.stagedIdempotencyRecords()) {
                    String uniqueKey = record.getUser().getId() + ":" + record.getIdempotencyKey();
                    if (committedIdempotency.containsKey(uniqueKey)) {
                        throw new DataIntegrityViolationException("uk_idempotency_user_key");
                    }
                }

                for (Map.Entry<Long, MonthlyBudget> entry : state.stagedBudgets().entrySet()) {
                    Long budgetId = entry.getKey();
                    Long expectedVersion = state.expectedVersions().get(budgetId);
                    MonthlyBudget current = committedBudgets.get(budgetId);
                    if (!expectedVersion.equals(current.getVersion())) {
                        optimisticLockCollisions.incrementAndGet();
                        throw new OptimisticLockingFailureException(
                                "Stale MonthlyBudget version: expected=" + expectedVersion
                                        + ", actual=" + current.getVersion());
                    }
                }

                for (Map.Entry<Long, MonthlyBudget> entry : state.stagedBudgets().entrySet()) {
                    MonthlyBudget updated = cloneBudget(entry.getValue());
                    ReflectionTestUtils.setField(updated, "version", entry.getValue().getVersion() + 1L);
                    committedBudgets.put(entry.getKey(), updated);
                }
                for (Expense expense : state.stagedExpenses()) {
                    committedExpenses.put(expense.getId(), expense);
                }
                for (IdempotencyRecord record : state.stagedIdempotencyRecords()) {
                    committedIdempotency.put(record.getUser().getId() + ":" + record.getIdempotencyKey(), record);
                }
            }
        }

        private static MonthlyBudget cloneBudget(MonthlyBudget source) {
            MonthlyBudget copy = new MonthlyBudget(
                    source.getUser(),
                    source.getCategory(),
                    source.getBudgetYear(),
                    source.getBudgetMonth(),
                    source.getLimitAmount(),
                    source.getCurrency());
            ReflectionTestUtils.setField(copy, "id", source.getId());
            ReflectionTestUtils.setField(copy, "spentAmount", source.getSpentAmount());
            ReflectionTestUtils.setField(copy, "alert80Sent", source.isAlert80Sent());
            ReflectionTestUtils.setField(copy, "alert100Sent", source.isAlert100Sent());
            ReflectionTestUtils.setField(copy, "version", source.getVersion());
            return copy;
        }
    }
}
