package com.aryan.expensetracker.expense.service;

import com.aryan.expensetracker.budget.service.BudgetSpendingTracker;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.common.util.MoneyUtils;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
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
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages expense lifecycle operations with idempotent creation, ownership enforcement,
 * soft deletion, and {@code @Version}-guarded monthly budget synchronization.
 */
@Service
public class ExpenseService {

    private record CanonicalCreateExpensePayload(
            Long categoryId,
            BigDecimal amount,
            String currency,
            String description,
            String merchant,
            LocalDate expenseDate,
            PaymentMethod paymentMethod) {
    }

    private final ExpenseRepository expenseRepository;
    private final UserRepository userRepository;
    private final CategoryService categoryService;
    private final BudgetSpendingTracker budgetSpendingTracker;
    private final IdempotencyService idempotencyService;
    private final OptimisticLockRetryExecutor optimisticLockRetryExecutor;
    private final ResourceAccessGuard resourceAccessGuard;
    private final Clock clock;

    @Autowired
    public ExpenseService(
            ExpenseRepository expenseRepository,
            UserRepository userRepository,
            CategoryService categoryService,
            BudgetSpendingTracker budgetSpendingTracker,
            IdempotencyService idempotencyService,
            OptimisticLockRetryExecutor optimisticLockRetryExecutor,
            ResourceAccessGuard resourceAccessGuard) {
        this(
                expenseRepository,
                userRepository,
                categoryService,
                budgetSpendingTracker,
                idempotencyService,
                optimisticLockRetryExecutor,
                resourceAccessGuard,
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
            Clock clock) {
        this.expenseRepository = expenseRepository;
        this.userRepository = userRepository;
        this.categoryService = categoryService;
        this.budgetSpendingTracker = budgetSpendingTracker;
        this.idempotencyService = idempotencyService;
        this.optimisticLockRetryExecutor = optimisticLockRetryExecutor;
        this.resourceAccessGuard = resourceAccessGuard;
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

        return idempotencyService.executeIdempotent(
                principal.getId(),
                idempotencyKey,
                "POST",
                ExpenseController.BASE_PATH,
                canonicalPayload,
                HttpStatus.CREATED.value(),
                ExpenseResponse.class,
                () -> persistNewExpense(principal, request, normalizedAmount, normalizedCurrency, paymentMethod));
    }

    @Transactional(readOnly = true)
    public Page<ExpenseResponse> listExpenses(Pageable pageable, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        return expenseRepository.findByUserIdAndDeletedFalse(principal.getId(), pageable)
                .map(ExpenseResponse::from);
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

        return optimisticLockRetryExecutor.executeInTransaction(() -> {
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
            return ExpenseResponse.from(saved);
        });
    }

    public void deleteExpense(Long expenseId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        optimisticLockRetryExecutor.executeInTransaction(() -> {
            Expense expense = requireOwnedActiveExpense(expenseId, principal);
            expense.markDeleted(clock.instant());
            Expense saved = expenseRepository.saveAndFlush(expense);
            budgetSpendingTracker.applyExpenseDeleted(
                    principal.getId(),
                    saved.getCategory().getId(),
                    saved.getExpenseDate().getYear(),
                    saved.getExpenseDate().getMonthValue(),
                    saved.getAmount());
            return null;
        });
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
