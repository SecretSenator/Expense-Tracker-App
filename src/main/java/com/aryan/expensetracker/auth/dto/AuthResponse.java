package com.aryan.expensetracker.auth.dto;

/**
 * Authentication response containing JWT access/refresh tokens, lifetimes, and user profile.
 */
public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresInSeconds,
        long refreshExpiresInSeconds,
        UserProfileResponse user) {

    public static AuthResponse bearer(
            String accessToken,
            String refreshToken,
            long expiresInSeconds,
            long refreshExpiresInSeconds,
            UserProfileResponse user) {
        return new AuthResponse(
                accessToken,
                refreshToken,
                "Bearer",
                expiresInSeconds,
                refreshExpiresInSeconds,
                user);
    }
}
