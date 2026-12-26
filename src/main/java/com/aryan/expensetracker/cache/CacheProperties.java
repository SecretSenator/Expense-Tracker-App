package com.aryan.expensetracker.cache;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing Redis summary cache TTL, anti-avalanche jitter,
 * and stampede mutex coordination.
 */
@Validated
@ConfigurationProperties(prefix = "app.cache")
public record CacheProperties(
        Boolean enabled,
        @NotNull Duration summaryTtl,
        @NotNull Duration summaryTtlJitter,
        @NotNull Duration stampedeLockLease,
        @NotNull Duration stampedeLockWaitTimeout) {

    public CacheProperties {
        if (enabled == null) {
            enabled = Boolean.TRUE;
        }
        if (summaryTtl == null || summaryTtl.isNegative() || summaryTtl.isZero()) {
            summaryTtl = Duration.ofMinutes(10);
        }
        if (summaryTtlJitter == null || summaryTtlJitter.isNegative()) {
            summaryTtlJitter = Duration.ofMinutes(2);
        }
        if (stampedeLockLease == null || stampedeLockLease.isNegative() || stampedeLockLease.isZero()) {
            stampedeLockLease = Duration.ofSeconds(3);
        }
        if (stampedeLockWaitTimeout == null || stampedeLockWaitTimeout.isNegative()) {
            stampedeLockWaitTimeout = Duration.ofMillis(250);
        }
    }

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    /**
     * Computes a randomized TTL in {@code [summaryTtl, summaryTtl + summaryTtlJitter]}
     * to spread expirations and prevent cache-avalanche thundering herds.
     */
    public Duration nextJitteredSummaryTtl() {
        long maxJitterMs = summaryTtlJitter.toMillis();
        if (maxJitterMs <= 0L) {
            return summaryTtl;
        }
        long jitterMs = ThreadLocalRandom.current().nextLong(maxJitterMs + 1L);
        return summaryTtl.plusMillis(jitterMs);
    }
}
