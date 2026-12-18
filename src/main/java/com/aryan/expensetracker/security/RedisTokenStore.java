package com.aryan.expensetracker.security;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis-backed token store supporting O(1) revoked {@code jti} blacklist lookups
 * and atomic refresh-token rotation with reuse detection.
 */
@Component
public class RedisTokenStore implements TokenStore {

    static final String BLACKLIST_KEY_PREFIX = "auth:blacklist:jti:";
    static final String SESSION_KEY_PREFIX = "auth:refresh:session:";
    private static final String BLACKLIST_VALUE = "REVOKED";

    private static final DefaultRedisScript<Long> ROTATE_REFRESH_SCRIPT = createRotateScript();

    private final StringRedisTemplate redisTemplate;

    public RedisTokenStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
    }

    @Override
    public void storeRefreshSession(String sessionId, Long userId, String refreshJti, Duration ttl) {
        if (isInvalidDuration(ttl)) {
            return;
        }
        redisTemplate.opsForValue().set(sessionKey(sessionId), sessionValue(userId, refreshJti), ttl);
    }

    @Override
    public RefreshRotationResult rotateRefreshSession(
            String sessionId,
            Long userId,
            String expectedCurrentJti,
            String newJti,
            Duration ttl) {
        if (isInvalidDuration(ttl)) {
            return RefreshRotationResult.MISSING_OR_EXPIRED;
        }
        Long result = redisTemplate.execute(
                ROTATE_REFRESH_SCRIPT,
                List.of(sessionKey(sessionId)),
                sessionValue(userId, expectedCurrentJti),
                sessionValue(userId, newJti),
                String.valueOf(ttl.toMillis()));
        if (Long.valueOf(1L).equals(result)) {
            return RefreshRotationResult.ROTATED;
        }
        if (Long.valueOf(-1L).equals(result)) {
            return RefreshRotationResult.REUSE_DETECTED;
        }
        return RefreshRotationResult.MISSING_OR_EXPIRED;
    }

    @Override
    public void revokeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        redisTemplate.delete(sessionKey(sessionId));
    }

    @Override
    public void blacklistJti(String jti, Duration ttl) {
        if (jti == null || jti.isBlank() || isInvalidDuration(ttl)) {
            return;
        }
        redisTemplate.opsForValue().set(blacklistKey(jti), BLACKLIST_VALUE, ttl);
    }

    @Override
    public boolean isJtiBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.hasKey(blacklistKey(jti)));
    }

    private static String blacklistKey(String jti) {
        return BLACKLIST_KEY_PREFIX + jti;
    }

    private static String sessionKey(String sessionId) {
        return SESSION_KEY_PREFIX + sessionId;
    }

    private static String sessionValue(Long userId, String jti) {
        return userId + ":" + jti;
    }

    private static boolean isInvalidDuration(Duration ttl) {
        return ttl == null || ttl.isNegative() || ttl.isZero() || ttl.toMillis() <= 0;
    }

    private static DefaultRedisScript<Long> createRotateScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local current = redis.call('GET', KEYS[1])
                if not current then
                    return 0
                end
                if current ~= ARGV[1] then
                    redis.call('DEL', KEYS[1])
                    return -1
                end
                redis.call('SET', KEYS[1], ARGV[2], 'PX', tonumber(ARGV[3]))
                return 1
                """);
        script.setResultType(Long.class);
        return script;
    }
}
