package com.aryan.expensetracker.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Request payload for rotating a refresh token into a fresh access/refresh token pair.
 */
public record RefreshTokenRequest(
        @NotBlank(message = "Refresh token is required")
        String refreshToken) {
}
