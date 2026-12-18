package com.aryan.expensetracker.auth.dto;

import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import java.time.Instant;

/**
 * Public user profile representation omitting sensitive credential fields.
 */
public record UserProfileResponse(
        Long id,
        String email,
        String fullName,
        Role role,
        boolean active,
        Instant createdAt) {

    public static UserProfileResponse from(User user) {
        return new UserProfileResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.isActive(),
                user.getCreatedAt());
    }
}
