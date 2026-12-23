package com.aryan.expensetracker.category.dto;

import com.aryan.expensetracker.domain.entity.Category;
import java.time.Instant;

/**
 * Public view of an expense category (system-seeded or user-owned).
 */
public record CategoryResponse(
        Long id,
        String name,
        String description,
        boolean systemDefault,
        Long ownerUserId,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

    public static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.getId(),
                category.getName(),
                category.getDescription(),
                category.isSystemDefault(),
                category.getUser() != null ? category.getUser().getId() : null,
                category.getVersion(),
                category.getCreatedAt(),
                category.getUpdatedAt());
    }
}
