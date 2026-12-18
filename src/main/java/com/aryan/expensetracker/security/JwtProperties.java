package com.aryan.expensetracker.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Strongly typed configuration properties for JWT signing and lifetimes.
 */
@Validated
@ConfigurationProperties(prefix = "app.security.jwt")
public record JwtProperties(
        @NotBlank String issuer,
        @NotBlank String secret,
        @Positive long accessTokenExpirationMs,
        @Positive long refreshTokenExpirationMs) {

    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "expense-tracker-api";
        }
    }
}
