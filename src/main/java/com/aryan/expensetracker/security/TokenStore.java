package com.aryan.expensetracker.security;

import java.time.Duration;

/**
 * Abstraction for managing active refresh sessions and revoked JWT {@code jti} entries.
 */
public interface TokenStore {

    enum RefreshRotationResult {
        ROTATED,
        MISSING_OR_EXPIRED,
        REUSE_DETECTED
    }

    void storeRefreshSession(String sessionId, Long userId, String refreshJti, Duration ttl);

    RefreshRotationResult rotateRefreshSession(
            String sessionId,
            Long userId,
            String expectedCurrentJti,
            String newJti,
            Duration ttl);

    void revokeSession(String sessionId);

    void blacklistJti(String jti, Duration ttl);

    boolean isJtiBlacklisted(String jti);
}
