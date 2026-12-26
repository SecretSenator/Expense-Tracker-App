package com.aryan.expensetracker.expense.service;

import com.aryan.expensetracker.budget.service.BudgetSpendingTracker;
import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.common.util.MoneyUtils;
import com.aryan.expensetracker.common.web.CursorPageResponse;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.ExpenseSpecification;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.ExpenseCursor;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.UpdateExpenseRequest;
import com.aryan.expensetracker.expense.web.ExpenseController;
import com.aryan.expensetracker.idempotency.IdempotencyService;
import com.aryan.expensetracker.idempotency.IdempotencyService.IdempotentResult;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages expense lifecycle operations with idempotent creation, ownership enforcement,
 * soft deletion, and {@code @Version}-guarded monthly budget synchronization.
 */
@Service
public class ExpenseService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 255;
    private static final Map<String, String> ALLOWED_SORT_FIELDS = Map.of(
            "id", "id",
            "expenseDate", "expenseDate",
            "amount", "amount",
            "createdAt", "createdAt",
            "updatedAt", "updatedAt",
            "merchant", "merchant",
            "categoryName", "category.name",
            "category.name", "category.name");

    private record CanonicalCreateExpensePayload(
            Long categoryId,
            BigDecimal amount,
            String currency,
            String description,
            String merchant,
            LocalDate expenseDate,
            PaymentMethod paymentMethod) {
    }

    private record UpdateExpenseOutcome(
            ExpenseResponse response,
            YearMonth previousPeriod,
            YearMonth currentPeriod) {
    }

    private final ExpenseRepository expenseRepository;
    private final UserRepository userRepository;
    private final CategoryService categoryService;
    private final BudgetSpendingTracker budgetSpendingTracker;
    private final IdempotencyService idempotencyService;
    private final OptimisticLockRetryExecutor optimisticLockRetryExecutor;
    private final ResourceAccessGuard resourceAccessGuard;
    private final ExpenseSummaryCache expenseSummaryCache;
    private final Clock clock;

    @Autowired
    public ExpenseService(
            ExpenseRepository expenseRepository,
            UserRepository userRepository,
            CategoryService categoryService,
            BudgetSpendingTracker budgetSpendingTracker,
            IdempotencyService idempotencyService,
            OptimisticLockRetryExecutor optimisticLockRetryExecutor,
            ResourceAccessGuard resourceAccessGuard,
            ExpenseSummaryCache expenseSummaryCache) {
        this(
                expenseRepository,
                userRepository,
                categoryService,
                budgetSpendingTracker,
                idempotencyService,
                optimisticLockRetryExecutor,
                resourceAccessGuard,
                expenseSummaryCache,
                Clock.systemUTC());
    }

    public ExpenseService(
            ExpenseRepository expenseRepository,
            UserRepository userRepository,
            CategoryService categoryService,
            BudgetSpendingTracker budgetSpendingTracker,
            IdempotencyService idempotencyService,
            OptimisticLockRetryExecutor optimisticLockRetryExecutor,
            ResourceAccessGuard resourceAccessGuard,
            ExpenseSummaryCache expenseSummaryCache,
            Clock clock) {
        this.expenseRepository = expenseRepository;
        this.userRepository = userRepository;
        this.categoryService = categoryService;
        this.budgetSpendingTracker = budgetSpendingTracker;
        this.idempotencyService = idempotencyService;
        this.optimisticLockRetryExecutor = optimisticLockRetryExecutor;
        this.resourceAccessGuard = resourceAccessGuard;
        this.expenseSummaryCache = Objects.requireNonNull(expenseSummaryCache, "expenseSummaryCache must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public IdempotentResult<ExpenseResponse> createExpense(
            CreateExpenseRequest request,
            String idempotencyKey,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        BigDecimal normalizedAmount = requirePositiveAmount(request.amount());
        String normalizedCurrency = MoneyUtils.requireValidCurrency(request.currency());
        PaymentMethod paymentMethod = request.paymentMethod() != null ? request.paymentMethod() : PaymentMethod.OTHER;

        CanonicalCreateExpensePayload canonicalPayload = new CanonicalCreateExpensePayload(
                request.categoryId(),
                normalizedAmount,
                normalizedCurrency,
                request.description().trim(),
                request.merchant() != null ? request.merchant().trim() : null,
                request.expenseDate(),
                paymentMethod);

        IdempotentResult<ExpenseResponse> result = idempotencyService.executeIdempotent(
                principal.getId(),
                idempotencyKey,
                "POST",
                ExpenseController.BASE_PATH,
                canonicalPayload,
                HttpStatus.CREATED.value(),
                ExpenseResponse.class,
                () -> persistNewExpense(principal, request, normalizedAmount, normalizedCurrency, paymentMethod));

        if (!result.replayed() && result.body() != null && result.body().expenseDate() != null) {
            expenseSummaryCache.evictForUserMonth(
                    principal.getId(),
                    YearMonth.from(result.body().expenseDate()));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Page<ExpenseResponse> listExpenses(Pageable pageable, UserPrincipal currentUser) {
        return listExpenses(ExpenseFilterCriteria.empty(), pageable, currentUser);
    }

    @Transactional(readOnly = true)
    public Page<ExpenseResponse> listExpenses(
            ExpenseFilterCriteria filter,
            Pageable pageable,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        ExpenseFilterCriteria normalizedFilter = normalizeAndValidateFilter(filter);
        Pageable normalizedPageable = normalizeAndValidatePageable(pageable);
        Specification<Expense> spec = ExpenseSpecification.withFilters(principal.getId(), normalizedFilter);
        return expenseRepository.findAll(spec, normalizedPageable)
                .map(ExpenseResponse::from);
    }

    @Transactional(readOnly = true)
    public CursorPageResponse<ExpenseResponse> listExpensesFeed(
            ExpenseFilterCriteria filter,
            String cursor,
            int size,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BusinessValidationException("size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        ExpenseFilterCriteria normalizedFilter = normalizeAndValidateFilter(filter);
        ExpenseCursor decodedCursor = ExpenseCursor.decode(cursor);

        Specification<Expense> spec = ExpenseSpecification.withFilters(principal.getId(), normalizedFilter)
                .and(ExpenseSpecification.afterCursor(decodedCursor));
        List<ExpenseResponse> fetched = expenseRepository.findFeed(spec, size + 1);
        boolean hasNext = fetched.size() > size;
        List<ExpenseResponse> items = hasNext ? List.copyOf(fetched.subList(0, size)) : List.copyOf(fetched);

        String nextCursor = null;
        if (hasNext && !items.isEmpty()) {
            ExpenseResponse last = items.get(items.size() - 1);
            nextCursor = new ExpenseCursor(last.expenseDate(), last.id()).encode();
        }
        return new CursorPageResponse<>(items, nextCursor, hasNext, items.size());
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpense(Long expenseId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        Expense expense = requireOwnedActiveExpense(expenseId, principal);
        return ExpenseResponse.from(expense);
    }

    public ExpenseResponse updateExpense(
            Long expenseId,
            UpdateExpenseRequest request,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        BigDecimal normalizedAmount = requirePositiveAmount(request.amount());
        String normalizedCurrency = MoneyUtils.requireValidCurrency(request.currency());

        UpdateExpenseOutcome outcome = optimisticLockRetryExecutor.executeInTransaction(() -> {
            Expense expense = requireOwnedActiveExpense(expenseId, principal);
            if (request.version() != null && !Objects.equals(request.version(), expense.getVersion())) {
                throw new ConflictException(
                        ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                        "Expense was modified concurrently. Please reload and retry.");
            }

            Long oldCategoryId = expense.getCategory().getId();
            int oldYear = expense.getExpenseDate().getYear();
            int oldMonth = expense.getExpenseDate().getMonthValue();
            BigDecimal oldAmount = expense.getAmount();

            Category newCategory = categoryService.requireAccessibleActiveCategory(request.categoryId(), principal);
            expense.updateDetails(
                    newCategory,
                    normalizedAmount,
                    normalizedCurrency,
                    request.description(),
                    request.merchant(),
                    request.expenseDate(),
                    request.paymentMethod());

            Expense saved = expenseRepository.saveAndFlush(expense);
            budgetSpendingTracker.applyExpenseUpdated(
                    principal.getId(),
                    oldCategoryId,
                    oldYear,
                    oldMonth,
                    oldAmount,
                    newCategory.getId(),
                    saved.getExpenseDate().getYear(),
                    saved.getExpenseDate().getMonthValue(),
                    saved.getAmount(),
                    saved.getCurrency());
            return new UpdateExpenseOutcome(
                    ExpenseResponse.from(saved),
                    YearMonth.of(oldYear, oldMonth),
                    YearMonth.from(saved.getExpenseDate()));
        });

        expenseSummaryCache.evictForUserMonth(principal.getId(), outcome.previousPeriod());
        if (!Objects.equals(outcome.previousPeriod(), outcome.currentPeriod())) {
            expenseSummaryCache.evictForUserMonth(principal.getId(), outcome.currentPeriod());
        }
        return outcome.response();
    }

    public void deleteExpense(Long expenseId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        YearMonth deletedPeriod = optimisticLockRetryExecutor.executeInTransaction(() -> {
            Expense expense = requireOwnedActiveExpense(expenseId, principal);
            expense.markDeleted(clock.instant());
            Expense saved = expenseRepository.saveAndFlush(expense);
            budgetSpendingTracker.applyExpenseDeleted(
                    principal.getId(),
                    saved.getCategory().getId(),
                    saved.getExpenseDate().getYear(),
                    saved.getExpenseDate().getMonthValue(),
                    saved.getAmount());
            return YearMonth.from(saved.getExpenseDate());
        });
        expenseSummaryCache.evictForUserMonth(principal.getId(), deletedPeriod);
    }

    private ExpenseResponse persistNewExpense(
            UserPrincipal principal,
            CreateExpenseRequest request,
            BigDecimal normalizedAmount,
            String normalizedCurrency,
            PaymentMethod paymentMethod) {
        User owner = userRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User " + principal.getId() + " not found"));
        Category category = categoryService.requireAccessibleActiveCategory(request.categoryId(), principal);

        Expense expense = new Expense(
                owner,
                category,
                normalizedAmount,
                normalizedCurrency,
                request.description(),
                request.merchant(),
                request.expenseDate(),
                paymentMethod);

        Expense saved = expenseRepository.saveAndFlush(expense);
        budgetSpendingTracker.applyExpenseCreated(
                principal.getId(),
                category.getId(),
                saved.getExpenseDate().getYear(),
                saved.getExpenseDate().getMonthValue(),
                saved.getAmount(),
                saved.getCurrency());
        return ExpenseResponse.from(saved);
    }

    private Expense requireOwnedActiveExpense(Long expenseId, UserPrincipal principal) {
        Expense expense = expenseRepository.findWithDetailsById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Expense " + expenseId + " not found"));
        resourceAccessGuard.assertOwner(expense.getUser().getId(), principal, "expense");
        if (expense.isDeleted()) {
            throw new ResourceNotFoundException("Expense " + expenseId + " not found");
        }
        return expense;
    }

    private static ExpenseFilterCriteria normalizeAndValidateFilter(ExpenseFilterCriteria filter) {
        if (filter == null) {
            return ExpenseFilterCriteria.empty();
        }
        if (filter.startDate() != null && filter.endDate() != null && filter.startDate().isAfter(filter.endDate())) {
            throw new BusinessValidationException("startDate must not be after endDate.");
        }
        if (filter.minAmount() != null && filter.minAmount().signum() < 0) {
            throw new BusinessValidationException("minAmount must not be negative.");
        }
        if (filter.maxAmount() != null && filter.maxAmount().signum() < 0) {
            throw new BusinessValidationException("maxAmount must not be negative.");
        }
        if (filter.minAmount() != null && filter.maxAmount() != null
                && filter.minAmount().compareTo(filter.maxAmount()) > 0) {
            throw new BusinessValidationException("minAmount must not exceed maxAmount.");
        }

        String normalizedCurrency = (filter.currency() != null && !filter.currency().isBlank())
                ? MoneyUtils.requireValidCurrency(filter.currency())
                : null;
        String normalizedSearch = (filter.search() != null && !filter.search().isBlank())
                ? filter.search().trim()
                : null;
        if (normalizedSearch != null && normalizedSearch.length() > MAX_SEARCH_LENGTH) {
            throw new BusinessValidationException("search must not exceed " + MAX_SEARCH_LENGTH + " characters.");
        }

        BigDecimal normalizedMin = filter.minAmount() != null ? MoneyUtils.normalize(filter.minAmount()) : null;
        BigDecimal normalizedMax = filter.maxAmount() != null ? MoneyUtils.normalize(filter.maxAmount()) : null;

        return new ExpenseFilterCriteria(
                filter.startDate(),
                filter.endDate(),
                filter.categoryId(),
                normalizedMin,
                normalizedMax,
                normalizedSearch,
                filter.paymentMethod(),
                normalizedCurrency);
    }

    private static Pageable normalizeAndValidatePageable(Pageable pageable) {
        if (pageable == null || pageable.isUnpaged()) {
            throw new BusinessValidationException("Pagination parameters are required.");
        }
        if (pageable.getPageSize() < 1 || pageable.getPageSize() > MAX_PAGE_SIZE) {
            throw new BusinessValidationException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }

        if (pageable.getSort().isUnsorted()) {
            return PageRequest.of(
                    pageable.getPageNumber(),
                    pageable.getPageSize(),
                    Sort.by(Sort.Order.desc("expenseDate"), Sort.Order.desc("id")));
        }

        List<Sort.Order> validatedOrders = new ArrayList<>();
        boolean hasIdTieBreaker = false;
        for (Sort.Order order : pageable.getSort()) {
            String mappedProperty = ALLOWED_SORT_FIELDS.get(order.getProperty());
            if (mappedProperty == null) {
                throw new BusinessValidationException("Unsupported sort property: " + order.getProperty());
            }
            if ("id".equals(mappedProperty)) {
                hasIdTieBreaker = true;
            }
            validatedOrders.add(new Sort.Order(order.getDirection(), mappedProperty));
        }
        if (!hasIdTieBreaker) {
            validatedOrders.add(Sort.Order.desc("id"));
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(validatedOrders));
    }

    private static BigDecimal requirePositiveAmount(BigDecimal amount) {
        try {
            return MoneyUtils.requirePositive(amount, "amount");
        } catch (IllegalArgumentException ex) {
            throw new BusinessValidationException(ex.getMessage());
        }
    }

    private static UserPrincipal requirePrincipal(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return currentUser;
    }
}
