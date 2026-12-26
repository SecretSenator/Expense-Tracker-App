package com.aryan.expensetracker.category.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.cache.ExpenseSummaryCache;
import com.aryan.expensetracker.category.dto.CategoryResponse;
import com.aryan.expensetracker.category.dto.CreateCategoryRequest;
import com.aryan.expensetracker.category.dto.UpdateCategoryRequest;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.CategoryRepository;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.MonthlyBudgetRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CategoryServiceTest {

    private CategoryRepository categoryRepository;
    private ExpenseRepository expenseRepository;
    private MonthlyBudgetRepository monthlyBudgetRepository;
    private UserRepository userRepository;
    private ExpenseSummaryCache expenseSummaryCache;
    private CategoryService categoryService;

    private User user1;
    private User user2;
    private UserPrincipal user1Principal;
    private Category systemCategory;
    private Category user1Category;
    private Category user2Category;

    @BeforeEach
    void setUp() {
        categoryRepository = mock(CategoryRepository.class);
        expenseRepository = mock(ExpenseRepository.class);
        monthlyBudgetRepository = mock(MonthlyBudgetRepository.class);
        userRepository = mock(UserRepository.class);
        expenseSummaryCache = mock(ExpenseSummaryCache.class);
        categoryService = new CategoryService(
                categoryRepository,
                expenseRepository,
                monthlyBudgetRepository,
                userRepository,
                new ResourceAccessGuard(),
                expenseSummaryCache);

        user1 = new User("u1@example.com", "hash", "User One", Role.ROLE_USER);
        ReflectionTestUtils.setField(user1, "id", 1L);
        user1Principal = UserPrincipal.fromUser(user1);

        user2 = new User("u2@example.com", "hash", "User Two", Role.ROLE_USER);
        ReflectionTestUtils.setField(user2, "id", 2L);

        systemCategory = new Category(null, "Food & Dining", "Meals", true);
        ReflectionTestUtils.setField(systemCategory, "id", 10L);
        ReflectionTestUtils.setField(systemCategory, "version", 0L);

        user1Category = new Category(user1, "Coffee", "Specialty coffee", false);
        ReflectionTestUtils.setField(user1Category, "id", 20L);
        ReflectionTestUtils.setField(user1Category, "version", 1L);

        user2Category = new Category(user2, "Pets", "Pet care", false);
        ReflectionTestUtils.setField(user2Category, "id", 30L);
        ReflectionTestUtils.setField(user2Category, "version", 0L);
    }

    @Test
    void listsVisibleCategoriesAndRestoresSoftDeletedCustomCategory() {
        when(categoryRepository.findAllVisibleToUser(1L)).thenReturn(List.of(systemCategory, user1Category));
        assertThat(categoryService.listCategories(user1Principal)).hasSize(2);

        Category deletedCategory = new Category(user1, "Fitness", "Old desc", false);
        ReflectionTestUtils.setField(deletedCategory, "id", 21L);
        deletedCategory.markDeleted();

        when(userRepository.findById(1L)).thenReturn(Optional.of(user1));
        when(categoryRepository.existsBySystemDefaultTrueAndDeletedFalseAndNameIgnoreCase("Fitness")).thenReturn(false);
        when(categoryRepository.findByUserIdAndNameIgnoreCase(1L, "Fitness")).thenReturn(Optional.of(deletedCategory));
        when(categoryRepository.saveAndFlush(deletedCategory)).thenReturn(deletedCategory);

        CategoryResponse restored = categoryService.createCategory(
                new CreateCategoryRequest(" Fitness ", "Gym membership"), user1Principal);

        assertThat(restored.id()).isEqualTo(21L);
        assertThat(restored.description()).isEqualTo("Gym membership");
        assertThat(deletedCategory.isDeleted()).isFalse();
    }

    @Test
    void enforcesOwnershipAndProtectsSystemCategoriesAndActiveReferences() {
        when(categoryRepository.findWithUserById(10L)).thenReturn(Optional.of(systemCategory));
        when(categoryRepository.findWithUserById(20L)).thenReturn(Optional.of(user1Category));
        when(categoryRepository.findWithUserById(30L)).thenReturn(Optional.of(user2Category));

        // Reading system category allowed; cross-user custom category forbidden
        assertThat(categoryService.getCategory(10L, user1Principal).name()).isEqualTo("Food & Dining");
        assertThatThrownBy(() -> categoryService.getCategory(30L, user1Principal))
                .isInstanceOf(ForbiddenException.class);

        // System categories cannot be updated or deleted
        assertThatThrownBy(() -> categoryService.updateCategory(
                10L, new UpdateCategoryRequest("Renamed", "Desc", null), user1Principal))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> categoryService.deleteCategory(10L, user1Principal))
                .isInstanceOf(ForbiddenException.class);

        // Stale version fails with OPTIMISTIC_LOCK_CONFLICT
        assertThatThrownBy(() -> categoryService.updateCategory(
                20L, new UpdateCategoryRequest("Coffee", "Updated", 0L), user1Principal))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getErrorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);

        // Deleting category referenced by active expenses fails with 409 DATA_CONFLICT
        when(expenseRepository.existsByCategoryIdAndDeletedFalse(20L)).thenReturn(true);
        assertThatThrownBy(() -> categoryService.deleteCategory(20L, user1Principal))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getErrorCode())
                .isEqualTo(ErrorCode.DATA_CONFLICT);

        // Once unreferenced, soft delete succeeds and subsequent get returns 404
        when(expenseRepository.existsByCategoryIdAndDeletedFalse(20L)).thenReturn(false);
        when(monthlyBudgetRepository.existsByCategoryId(20L)).thenReturn(false);
        categoryService.deleteCategory(20L, user1Principal);
        verify(categoryRepository).saveAndFlush(user1Category);
        assertThat(user1Category.isDeleted()).isTrue();

        assertThatThrownBy(() -> categoryService.getCategory(20L, user1Principal))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void evictsUserSummaryCachesOnlyWhenCategoryNameChanges() {
        when(categoryRepository.findWithUserById(20L)).thenReturn(Optional.of(user1Category));
        when(categoryRepository.existsBySystemDefaultTrueAndDeletedFalseAndNameIgnoreCase("Specialty Coffee"))
                .thenReturn(false);
        when(categoryRepository.findByUserIdAndNameIgnoreCase(1L, "Specialty Coffee"))
                .thenReturn(Optional.empty());
        when(categoryRepository.saveAndFlush(user1Category)).thenReturn(user1Category);

        // Same name, description change only -> no cache eviction
        categoryService.updateCategory(
                20L, new UpdateCategoryRequest("Coffee", "Morning brew", 1L), user1Principal);
        verify(expenseSummaryCache, never()).evictAllForUser(1L);

        // Name changed -> evicts user summary caches
        categoryService.updateCategory(
                20L, new UpdateCategoryRequest("Specialty Coffee", "Morning brew", 1L), user1Principal);
        verify(expenseSummaryCache).evictAllForUser(1L);
    }
}
