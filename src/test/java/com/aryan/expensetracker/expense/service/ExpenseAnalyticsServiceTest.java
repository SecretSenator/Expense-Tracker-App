package com.aryan.expensetracker.expense.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CategorySpendingProjection;
import com.aryan.expensetracker.expense.dto.CurrencySpendingProjection;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import com.aryan.expensetracker.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

class ExpenseAnalyticsServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-24T12:00:00Z");

    private ExpenseRepository expenseRepository;
    private ExpenseSummaryCache passThroughCache;
    private ExpenseAnalyticsService analyticsService;
    private UserPrincipal userPrincipal;

    @BeforeEach
    void setUp() {
        expenseRepository = mock(ExpenseRepository.class);
        passThroughCache = new ExpenseSummaryCache() {
            @Override
            public MonthlyExpenseSummaryResponse getOrLoadMonthlySummary(
                    Long userId, YearMonth period, String currency,
                    Supplier<MonthlyExpenseSummaryResponse> loader) {
                return loader.get();
            }

            @Override
            public CategoryBreakdownResponse getOrLoadCategoryBreakdown(
                    Long userId, LocalDate startDate, LocalDate endDate, String currency,
                    Supplier<CategoryBreakdownResponse> loader) {
                return loader.get();
            }

            @Override
            public void evictForUserMonth(Long userId, YearMonth period) {
            }

            @Override
            public void evictAllForUser(Long userId) {
            }
        };
        analyticsService = new ExpenseAnalyticsService(
                expenseRepository,
                passThroughCache,
                TransactionOperations.withoutTransaction(),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        User user = new User("u1@example.com", "hash", "User One", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 1L);
        userPrincipal = UserPrincipal.fromUser(user);
    }

    @Test
    void computesMonthlySummaryWithDefaultPeriodAndExactBigDecimalAverages() {
        when(expenseRepository.summarizeByCurrency(
                1L, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), null))
                .thenReturn(List.of(
                        new CurrencySpendingProjection(
                                "INR", 3L, new BigDecimal("1000.00"), new BigDecimal("150.00"), new BigDecimal("500.00")),
                        new CurrencySpendingProjection(
                                "USD", 2L, new BigDecimal("50.00"), new BigDecimal("20.00"), new BigDecimal("30.00"))));

        MonthlyExpenseSummaryResponse summary = analyticsService.getMonthlySummary(null, null, null, userPrincipal);

        assertThat(summary.year()).isEqualTo(2026);
        assertThat(summary.month()).isEqualTo(12);
        assertThat(summary.startDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(summary.endDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(summary.totalCount()).isEqualTo(5L);
        assertThat(summary.byCurrency()).hasSize(2);

        assertThat(summary.byCurrency().get(0).currency()).isEqualTo("INR");
        assertThat(summary.byCurrency().get(0).totalAmount()).isEqualByComparingTo("1000.0000");
        assertThat(summary.byCurrency().get(0).averageAmount()).isEqualByComparingTo("333.3333");
        assertThat(summary.byCurrency().get(0).minAmount()).isEqualByComparingTo("150.0000");
        assertThat(summary.byCurrency().get(0).maxAmount()).isEqualByComparingTo("500.0000");

        assertThat(summary.byCurrency().get(1).currency()).isEqualTo("USD");
        assertThat(summary.byCurrency().get(1).averageAmount()).isEqualByComparingTo("25.0000");
    }

    @Test
    void computesCategoryBreakdownWithPerCurrencySharePercentages() {
        when(expenseRepository.summarizeByCategory(
                1L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "INR"))
                .thenReturn(List.of(
                        new CategorySpendingProjection(10L, "Food & Dining", "INR", 4L, new BigDecimal("750.00")),
                        new CategorySpendingProjection(11L, "Travel", "INR", 1L, new BigDecimal("250.00"))));

        CategoryBreakdownResponse breakdown = analyticsService.getCategoryBreakdown(
                2026, 11, null, null, "inr", userPrincipal);

        assertThat(breakdown.startDate()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(breakdown.endDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(breakdown.totalCount()).isEqualTo(5L);
        assertThat(breakdown.categories()).hasSize(2);
        assertThat(breakdown.categories().get(0).sharePercentage()).isEqualByComparingTo("75.00");
        assertThat(breakdown.categories().get(1).sharePercentage()).isEqualByComparingTo("25.00");

        verify(expenseRepository).summarizeByCategory(
                1L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), "INR");
    }

    @Test
    void supportsCustomDateRangeAndValidatesPeriodInputs() {
        LocalDate start = LocalDate.of(2026, 10, 1);
        LocalDate end = LocalDate.of(2026, 12, 15);
        when(expenseRepository.summarizeByCategory(1L, start, end, null)).thenReturn(List.of());

        CategoryBreakdownResponse response = analyticsService.getCategoryBreakdown(
                null, null, start, end, null, userPrincipal);

        assertThat(response.startDate()).isEqualTo(start);
        assertThat(response.endDate()).isEqualTo(end);
        assertThat(response.totalCount()).isZero();
        assertThat(response.categories()).isEmpty();

        assertThatThrownBy(() -> analyticsService.getMonthlySummary(2026, null, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getMonthlySummary(2026, 13, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getMonthlySummary(1900, 1, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getMonthlySummary(2026, 12, "INVALID", userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getCategoryBreakdown(
                2026, 12, start, end, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getCategoryBreakdown(
                null, null, end, start, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getCategoryBreakdown(
                null, null, start, null, null, userPrincipal))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> analyticsService.getMonthlySummary(2026, 12, null, null))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void returnsCachedSummaryDirectlyWithoutHittingRepositoryOnCacheHit() {
        MonthlyExpenseSummaryResponse cached = new MonthlyExpenseSummaryResponse(
                2026, 12, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 0L, List.of());
        ExpenseSummaryCache stubHitCache = new ExpenseSummaryCache() {
            @Override
            public MonthlyExpenseSummaryResponse getOrLoadMonthlySummary(
                    Long userId, YearMonth period, String currency,
                    Supplier<MonthlyExpenseSummaryResponse> loader) {
                return cached;
            }

            @Override
            public CategoryBreakdownResponse getOrLoadCategoryBreakdown(
                    Long userId, LocalDate startDate, LocalDate endDate, String currency,
                    Supplier<CategoryBreakdownResponse> loader) {
                return loader.get();
            }

            @Override
            public void evictForUserMonth(Long userId, YearMonth period) {
            }

            @Override
            public void evictAllForUser(Long userId) {
            }
        };
        ExpenseAnalyticsService cachedService = new ExpenseAnalyticsService(
                expenseRepository,
                stubHitCache,
                TransactionOperations.withoutTransaction(),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        MonthlyExpenseSummaryResponse result = cachedService.getMonthlySummary(2026, 12, "INR", userPrincipal);
        assertThat(result).isSameAs(cached);
        verifyNoInteractions(expenseRepository);
    }
}
