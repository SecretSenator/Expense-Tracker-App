package com.aryan.expensetracker.category.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Request payload for updating a user-owned expense category.
 */
public record UpdateCategoryRequest(
        @NotBlank(message = "Category name must not be blank")
        @Size(max = 80, message = "Category name must not exceed 80 characters")
        String name,

        @Size(max = 255, message = "Category description must not exceed 255 characters")
        String description,

        @PositiveOrZero(message = "version must not be negative")
        Long version) {
}
