package com.aryan.expensetracker.idempotency;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties governing idempotency key retention and Redis lock coordination.
 */
@Validated
@ConfigurationProperties(prefix = "app.idempotency")
public record IdempotencyProperties(
        @NotNull Duration ttl,
        @NotNull Duration lockWaitTimeout,
        @NotNull Duration lockLease) {

    public IdempotencyProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            ttl = Duration.ofHours(24);
        }
        if (lockWaitTimeout == null || lockWaitTimeout.isNegative()) {
            lockWaitTimeout = Duration.ofSeconds(2);
        }
        if (lockLease == null || lockLease.isNegative() || lockLease.isZero()) {
            lockLease = Duration.ofSeconds(10);
        }
    }
}
