package com.aryan.expensetracker.common.concurrency;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for bounded optimistic lock retries across concurrent financial updates.
 */
@Validated
@ConfigurationProperties(prefix = "app.concurrency")
public record OptimisticLockProperties(
        @Min(1) int optimisticLockMaxAttempts,
        @Min(0) long optimisticLockInitialBackoffMs,
        @Min(0) long optimisticLockMaxBackoffMs) {

    public OptimisticLockProperties {
        if (optimisticLockMaxAttempts < 1) {
            optimisticLockMaxAttempts = 5;
        }
        if (optimisticLockInitialBackoffMs < 0) {
            optimisticLockInitialBackoffMs = 10;
        }
        if (optimisticLockMaxBackoffMs < optimisticLockInitialBackoffMs) {
            optimisticLockMaxBackoffMs = Math.max(optimisticLockInitialBackoffMs, 50);
        }
    }
}
