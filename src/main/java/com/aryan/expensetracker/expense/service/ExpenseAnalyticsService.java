package com.aryan.expensetracker.expense.service;

import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.common.util.MoneyUtils;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownItemResponse;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CategorySpendingProjection;
import com.aryan.expensetracker.expense.dto.CurrencySpendingProjection;
import com.aryan.expensetracker.expense.dto.CurrencySummaryResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import com.aryan.expensetracker.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Computes optimized single-query monthly spending summaries and category breakdowns
 * grouped per currency, backed by Redis cache-aside summaries so cache hits require
 * zero database connections.
 */
@Service
public class ExpenseAnalyticsService {

    private static final int MIN_YEAR = 1970;
    private static final int MAX_YEAR = 2100;

    private final ExpenseRepository expenseRepository;
    private final ExpenseSummaryCache expenseSummaryCache;
    private final TransactionOperations readTxOperations;
    private final Clock clock;

    @Autowired
    public ExpenseAnalyticsService(
            ExpenseRepository expenseRepository,
            ExpenseSummaryCache expenseSummaryCache,
            PlatformTransactionManager transactionManager) {
        this(
                expenseRepository,
                expenseSummaryCache,
                createReadOnlyTemplate(transactionManager),
                Clock.systemUTC());
    }

    public ExpenseAnalyticsService(
            ExpenseRepository expenseRepository,
            ExpenseSummaryCache expenseSummaryCache,
            TransactionOperations readTxOperations,
            Clock clock) {
        this.expenseRepository = Objects.requireNonNull(expenseRepository, "expenseRepository must not be null");
        this.expenseSummaryCache = Objects.requireNonNull(expenseSummaryCache, "expenseSummaryCache must not be null");
        this.readTxOperations = Objects.requireNonNull(readTxOperations, "readTxOperations must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public MonthlyExpenseSummaryResponse getMonthlySummary(
            Integer year,
            Integer month,
            String currency,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        YearMonth period = resolveYearMonth(year, month);
        String normalizedCurrency = normalizeOptionalCurrency(currency);

        return expenseSummaryCache.getOrLoadMonthlySummary(
                principal.getId(),
                period,
                normalizedCurrency,
                () -> readTxOperations.execute(status ->
                        loadMonthlySummary(principal.getId(), period, normalizedCurrency)));
    }

    public CategoryBreakdownResponse getCategoryBreakdown(
            Integer year,
            Integer month,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        DateWindow window = resolveDateWindow(year, month, startDate, endDate);
        String normalizedCurrency = normalizeOptionalCurrency(currency);

        return expenseSummaryCache.getOrLoadCategoryBreakdown(
                principal.getId(),
                window.startDate(),
                window.endDate(),
                normalizedCurrency,
                () -> readTxOperations.execute(status ->
                        loadCategoryBreakdown(principal.getId(), window, normalizedCurrency)));
    }

    private MonthlyExpenseSummaryResponse loadMonthlySummary(
            Long userId,
            YearMonth period,
            String normalizedCurrency) {
        LocalDate startDate = period.atDay(1);
        LocalDate endDate = period.atEndOfMonth();

        List<CurrencySpendingProjection> rows = expenseRepository.summarizeByCurrency(
                userId, startDate, endDate, normalizedCurrency);

        List<CurrencySummaryResponse> byCurrency = rows.stream()
                .map(ExpenseAnalyticsService::toCurrencySummary)
                .toList();
        long totalCount = byCurrency.stream()
                .mapToLong(CurrencySummaryResponse::expenseCount)
                .sum();

        return new MonthlyExpenseSummaryResponse(
                period.getYear(),
                period.getMonthValue(),
                startDate,
                endDate,
                totalCount,
                byCurrency);
    }

    private CategoryBreakdownResponse loadCategoryBreakdown(
            Long userId,
            DateWindow window,
            String normalizedCurrency) {
        List<CategorySpendingProjection> rows = expenseRepository.summarizeByCategory(
                userId, window.startDate(), window.endDate(), normalizedCurrency);

        Map<String, BigDecimal> totalsByCurrency = new LinkedHashMap<>();
        for (CategorySpendingProjection row : rows) {
            BigDecimal normalizedTotal = MoneyUtils.normalize(row.totalAmount());
            totalsByCurrency.merge(row.currency(), normalizedTotal, (a, b) -> MoneyUtils.normalize(a.add(b)));
        }

        List<CategoryBreakdownItemResponse> items = rows.stream()
                .map(row -> toCategoryBreakdownItem(row, totalsByCurrency.get(row.currency())))
                .toList();
        long totalCount = items.stream()
                .mapToLong(CategoryBreakdownItemResponse::expenseCount)
                .sum();

        return new CategoryBreakdownResponse(
                window.startDate(),
                window.endDate(),
                totalCount,
                items);
    }

    private static TransactionOperations createReadOnlyTemplate(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        template.setReadOnly(true);
        return template;
    }

    private YearMonth resolveYearMonth(Integer year, Integer month) {
        if (year == null && month == null) {
            return YearMonth.now(clock);
        }
        if (year == null || month == null) {
            throw new BusinessValidationException("Both year and month must be provided together.");
        }
        if (year < MIN_YEAR || year > MAX_YEAR) {
            throw new BusinessValidationException("year must be between 1970 and 2100.");
        }
        if (month < 1 || month > 12) {
            throw new BusinessValidationException("month must be between 1 and 12.");
        }
        return YearMonth.of(year, month);
    }

    private DateWindow resolveDateWindow(
            Integer year,
            Integer month,
            LocalDate startDate,
            LocalDate endDate) {
        boolean hasYearMonth = year != null || month != null;
        boolean hasDateRange = startDate != null || endDate != null;
        if (hasYearMonth && hasDateRange) {
            throw new BusinessValidationException("Specify either year/month or startDate/endDate, not both.");
        }
        if (hasDateRange) {
            if (startDate == null || endDate == null) {
                throw new BusinessValidationException("Both startDate and endDate must be provided together.");
            }
            if (startDate.isAfter(endDate)) {
                throw new BusinessValidationException("startDate must not be after endDate.");
            }
            return new DateWindow(startDate, endDate);
        }
        YearMonth period = resolveYearMonth(year, month);
        return new DateWindow(period.atDay(1), period.atEndOfMonth());
    }

    private static CurrencySummaryResponse toCurrencySummary(CurrencySpendingProjection row) {
        BigDecimal total = MoneyUtils.normalize(row.totalAmount());
        BigDecimal avg = row.expenseCount() > 0
                ? total.divide(BigDecimal.valueOf(row.expenseCount()), MoneyUtils.MONEY_SCALE, MoneyUtils.ROUNDING_MODE)
                : MoneyUtils.normalize(BigDecimal.ZERO);
        return new CurrencySummaryResponse(
                row.currency(),
                row.expenseCount(),
                total,
                avg,
                MoneyUtils.normalize(row.minAmount()),
                MoneyUtils.normalize(row.maxAmount()));
    }

    private static CategoryBreakdownItemResponse toCategoryBreakdownItem(
            CategorySpendingProjection row,
            BigDecimal currencyTotal) {
        BigDecimal total = MoneyUtils.normalize(row.totalAmount());
        BigDecimal share = currencyTotal != null && currencyTotal.signum() > 0
                ? MoneyUtils.percentageOf(total, currencyTotal)
                : BigDecimal.ZERO.setScale(2, MoneyUtils.ROUNDING_MODE);
        return new CategoryBreakdownItemResponse(
                row.categoryId(),
                row.categoryName(),
                row.currency(),
                row.expenseCount(),
                total,
                share);
    }

    private static String normalizeOptionalCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return null;
        }
        return MoneyUtils.requireValidCurrency(currency);
    }

    private static UserPrincipal requirePrincipal(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return currentUser;
    }

    private record DateWindow(LocalDate startDate, LocalDate endDate) {
    }
}
