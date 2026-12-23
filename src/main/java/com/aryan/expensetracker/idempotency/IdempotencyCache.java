package com.aryan.expensetracker.idempotency;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Fast-path cache and distributed in-flight lock abstraction for idempotent API execution.
 */
public interface IdempotencyCache {

    record CachedEntry(
            String requestMethod,
            String requestPath,
            String requestHash,
            int responseStatus,
            String responseBody,
            Instant expiresAt) {

        public boolean isExpired(Instant now) {
            return !expiresAt.isAfter(now);
        }
    }

    Optional<CachedEntry> get(Long userId, String idempotencyKey);

    void put(Long userId, String idempotencyKey, CachedEntry entry, Duration ttl);

    void evict(Long userId, String idempotencyKey);

    boolean tryAcquireLock(Long userId, String idempotencyKey, String lockToken, Duration lease);

    void releaseLock(Long userId, String idempotencyKey, String lockToken);
}
