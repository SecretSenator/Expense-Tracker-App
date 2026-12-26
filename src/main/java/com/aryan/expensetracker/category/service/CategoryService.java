package com.aryan.expensetracker.category.service;

import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.category.dto.CategoryResponse;
import com.aryan.expensetracker.category.dto.CreateCategoryRequest;
import com.aryan.expensetracker.category.dto.UpdateCategoryRequest;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.CategoryRepository;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.util.List;
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Manages system-visible and user-owned expense categories with ownership enforcement
 * and soft-delete integrity guards.
 */
@Service
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final ExpenseRepository expenseRepository;
    private final MonthlyBudgetRepository monthlyBudgetRepository;
    private final UserRepository userRepository;
    private final ResourceAccessGuard resourceAccessGuard;
    private final ExpenseSummaryCache expenseSummaryCache;

    public CategoryService(
            CategoryRepository categoryRepository,
            ExpenseRepository expenseRepository,
            MonthlyBudgetRepository monthlyBudgetRepository,
            UserRepository userRepository,
            ResourceAccessGuard resourceAccessGuard,
            ExpenseSummaryCache expenseSummaryCache) {
        this.categoryRepository = categoryRepository;
        this.expenseRepository = expenseRepository;
        this.monthlyBudgetRepository = monthlyBudgetRepository;
        this.userRepository = userRepository;
        this.resourceAccessGuard = resourceAccessGuard;
        this.expenseSummaryCache = Objects.requireNonNull(expenseSummaryCache, "expenseSummaryCache must not be null");
    }

    @Transactional(readOnly = true)
    public List<CategoryResponse> listCategories(UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        return categoryRepository.findAllVisibleToUser(principal.getId()).stream()
                .map(CategoryResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public CategoryResponse getCategory(Long categoryId, UserPrincipal currentUser) {
        Category category = requireAccessibleActiveCategory(categoryId, currentUser);
        return CategoryResponse.from(category);
    }

    @Transactional
    public CategoryResponse createCategory(CreateCategoryRequest request, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        String trimmedName = request.name().trim();

        if (categoryRepository.existsBySystemDefaultTrueAndDeletedFalseAndNameIgnoreCase(trimmedName)) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "A system default category named '" + trimmedName + "' already exists.");
        }

        User owner = userRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User " + principal.getId() + " not found"));

        Category categoryToSave = categoryRepository.findByUserIdAndNameIgnoreCase(principal.getId(), trimmedName)
                .map(existing -> {
                    if (!existing.isDeleted()) {
                        throw new ConflictException(
                                ErrorCode.DATA_CONFLICT,
                                "Category '" + trimmedName + "' already exists.");
                    }
                    existing.restore(trimmedName, request.description());
                    return existing;
                })
                .orElseGet(() -> new Category(owner, trimmedName, request.description(), false));

        try {
            Category saved = categoryRepository.saveAndFlush(categoryToSave);
            return CategoryResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "Category '" + trimmedName + "' already exists.");
        }
    }

    @Transactional
    public CategoryResponse updateCategory(
            Long categoryId,
            UpdateCategoryRequest request,
            UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        Category category = requireMutableOwnedActiveCategory(categoryId, principal, "modified");

        if (request.version() != null && !Objects.equals(request.version(), category.getVersion())) {
            throw new ConflictException(
                    ErrorCode.OPTIMISTIC_LOCK_CONFLICT,
                    "Category was modified concurrently by another request. Please reload and retry.");
        }

        String trimmedName = request.name().trim();
        if (!category.getName().equalsIgnoreCase(trimmedName)) {
            if (categoryRepository.existsBySystemDefaultTrueAndDeletedFalseAndNameIgnoreCase(trimmedName)) {
                throw new ConflictException(
                        ErrorCode.DATA_CONFLICT,
                        "A system default category named '" + trimmedName + "' already exists.");
            }
            categoryRepository.findByUserIdAndNameIgnoreCase(principal.getId(), trimmedName)
                    .filter(other -> !Objects.equals(other.getId(), categoryId))
                    .ifPresent(other -> {
                        throw new ConflictException(
                                ErrorCode.DATA_CONFLICT,
                                "Category '" + trimmedName + "' already exists.");
                    });
        }

        String previousName = category.getName();
        category.updateDetails(trimmedName, request.description());
        try {
            Category saved = categoryRepository.saveAndFlush(category);
            if (!Objects.equals(previousName, saved.getName())) {
                evictUserSummariesAfterCommit(principal.getId());
            }
            return CategoryResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "Category '" + trimmedName + "' already exists.");
        }
    }

    @Transactional
    public void deleteCategory(Long categoryId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        Category category = requireMutableOwnedActiveCategory(categoryId, principal, "deleted");

        if (expenseRepository.existsByCategoryIdAndDeletedFalse(categoryId)) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "Cannot delete category while active expenses reference it.");
        }
        if (monthlyBudgetRepository.existsByCategoryId(categoryId)) {
            throw new ConflictException(
                    ErrorCode.DATA_CONFLICT,
                    "Cannot delete category while monthly budgets reference it.");
        }

        category.markDeleted();
        categoryRepository.saveAndFlush(category);
    }

    /**
     * Resolves an active (non-deleted) category visible to {@code currentUser}
     * (either a system default category or owned by {@code currentUser}).
     */
    public Category requireAccessibleActiveCategory(Long categoryId, UserPrincipal currentUser) {
        UserPrincipal principal = requirePrincipal(currentUser);
        Category category = categoryRepository.findWithUserById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category " + categoryId + " not found"));

        if (!category.isSystemDefault()) {
            Long ownerId = category.getUser() != null ? category.getUser().getId() : null;
            resourceAccessGuard.assertOwner(ownerId, principal, "category");
        }
        if (category.isDeleted()) {
            throw new ResourceNotFoundException("Category " + categoryId + " not found");
        }
        return category;
    }

    private Category requireMutableOwnedActiveCategory(
            Long categoryId,
            UserPrincipal currentUser,
            String actionVerb) {
        Category category = categoryRepository.findWithUserById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Category " + categoryId + " not found"));

        if (category.isSystemDefault()) {
            throw new ForbiddenException("System default categories cannot be " + actionVerb + ".");
        }
        Long ownerId = category.getUser() != null ? category.getUser().getId() : null;
        resourceAccessGuard.assertOwner(ownerId, currentUser, "category");
        if (category.isDeleted()) {
            throw new ResourceNotFoundException("Category " + categoryId + " not found");
        }
        return category;
    }

    private void evictUserSummariesAfterCommit(Long userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    expenseSummaryCache.evictAllForUser(userId);
                }
            });
        } else {
            expenseSummaryCache.evictAllForUser(userId);
        }
    }

    private static UserPrincipal requirePrincipal(UserPrincipal currentUser) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        return currentUser;
    }
}
