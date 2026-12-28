package com.aryan.expensetracker.ratelimit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing Redis-backed Token Bucket rate limiting policies.
 */
@Validated
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        Boolean enabled,
        Boolean trustForwardedHeaders,
        @Valid PolicyConfig auth,
        @Valid PolicyConfig expensesWrite,
        @Valid PolicyConfig expensesRead) {

    public record PolicyConfig(
            @Min(1) long capacity,
            @NotNull Duration window) {

        public PolicyConfig {
            if (capacity <= 0L) {
                capacity = 10L;
            }
            if (window == null || window.isNegative() || window.isZero()) {
                window = Duration.ofMinutes(1);
            }
        }
    }

    public RateLimitProperties {
        if (enabled == null) {
            enabled = Boolean.TRUE;
        }
        if (trustForwardedHeaders == null) {
            trustForwardedHeaders = Boolean.FALSE;
        }
        if (auth == null) {
            auth = new PolicyConfig(10L, Duration.ofMinutes(1));
        }
        if (expensesWrite == null) {
            expensesWrite = new PolicyConfig(30L, Duration.ofMinutes(1));
        }
        if (expensesRead == null) {
            expensesRead = new PolicyConfig(120L, Duration.ofMinutes(1));
        }
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public boolean isTrustForwardedHeaders() {
        return Boolean.TRUE.equals(trustForwardedHeaders);
    }
}
