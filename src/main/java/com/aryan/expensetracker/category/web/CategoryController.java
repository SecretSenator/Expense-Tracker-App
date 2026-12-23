package com.aryan.expensetracker.category.web;

import com.aryan.expensetracker.category.dto.CategoryResponse;
import com.aryan.expensetracker.category.dto.CreateCategoryRequest;
import com.aryan.expensetracker.category.dto.UpdateCategoryRequest;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for listing system categories and managing user-owned custom categories.
 */
@RestController
@RequestMapping("/api/v1/categories")
@Tag(name = "Categories", description = "System default and user-owned expense categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    @Operation(summary = "List visible categories", description = "Returns active system categories and caller's custom categories")
    public ResponseEntity<List<CategoryResponse>> listCategories(
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(categoryService.listCategories(principal));
    }

    @GetMapping("/{categoryId}")
    @Operation(summary = "Get category by ID", description = "Returns a system category or a custom category owned by the caller")
    public ResponseEntity<CategoryResponse> getCategory(
            @PathVariable Long categoryId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(categoryService.getCategory(categoryId, principal));
    }

    @PostMapping
    @Operation(summary = "Create custom category", description = "Creates a user-owned category (restores if previously soft-deleted)")
    public ResponseEntity<CategoryResponse> createCategory(
            @Valid @RequestBody CreateCategoryRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        CategoryResponse created = categoryService.createCategory(request, principal);
        return ResponseEntity.created(URI.create("/api/v1/categories/" + created.id())).body(created);
    }

    @PutMapping("/{categoryId}")
    @Operation(summary = "Update custom category", description = "Updates a user-owned custom category with optional optimistic version check")
    public ResponseEntity<CategoryResponse> updateCategory(
            @PathVariable Long categoryId,
            @Valid @RequestBody UpdateCategoryRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(categoryService.updateCategory(categoryId, request, principal));
    }

    @DeleteMapping("/{categoryId}")
    @Operation(summary = "Delete custom category", description = "Soft-deletes a user-owned category when no active expenses or budgets reference it")
    public ResponseEntity<Void> deleteCategory(
            @PathVariable Long categoryId,
            @AuthenticationPrincipal UserPrincipal principal) {
        categoryService.deleteCategory(categoryId, principal);
        return ResponseEntity.noContent().build();
    }
}
