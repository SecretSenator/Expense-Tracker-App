package com.aryan.expensetracker.config;

import com.aryan.expensetracker.common.concurrency.OptimisticLockProperties;
import com.aryan.expensetracker.idempotency.IdempotencyProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Enables configuration property bindings for Day 3 concurrency and idempotency settings.
 */
@Configuration
@EnableConfigurationProperties({IdempotencyProperties.class, OptimisticLockProperties.class})
public class ConcurrencyConfig {
}
