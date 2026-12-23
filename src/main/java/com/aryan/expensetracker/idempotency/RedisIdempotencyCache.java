package com.aryan.expensetracker.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link IdempotencyCache} using JSON serialization and atomic lock release.
 * Redis failures degrade gracefully to the MySQL {@code idempotency_records} unique constraint.
 */
@Component
public class RedisIdempotencyCache implements IdempotencyCache {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyCache.class);
    static final String CACHE_KEY_PREFIX = "idempotency:v1:";
    static final String LOCK_KEY_PREFIX = "idempotency:lock:v1:";

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = createReleaseLockScript();

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisIdempotencyCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public Optional<CachedEntry> get(Long userId, String idempotencyKey) {
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey(userId, idempotencyKey));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, CachedEntry.class));
        } catch (DataAccessException | JsonProcessingException ex) {
            log.warn("Redis idempotency cache read failed for userId={}; falling back to DB", userId, ex);
            return Optional.empty();
        }
    }

    @Override
    public void put(Long userId, String idempotencyKey, CachedEntry entry, Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            String serialized = objectMapper.writeValueAsString(entry);
            redisTemplate.opsForValue().set(cacheKey(userId, idempotencyKey), serialized, ttl);
        } catch (DataAccessException | JsonProcessingException ex) {
            log.warn("Redis idempotency cache write failed for userId={}; DB remains authoritative", userId, ex);
        }
    }

    @Override
    public void evict(Long userId, String idempotencyKey) {
        try {
            redisTemplate.delete(cacheKey(userId, idempotencyKey));
        } catch (DataAccessException ex) {
            log.warn("Redis idempotency cache evict failed for userId={}", userId, ex);
        }
    }

    @Override
    public boolean tryAcquireLock(Long userId, String idempotencyKey, String lockToken, Duration lease) {
        if (lease == null || lease.isNegative() || lease.isZero()) {
            return false;
        }
        try {
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(lockKey(userId, idempotencyKey), lockToken, lease);
            return Boolean.TRUE.equals(acquired);
        } catch (DataAccessException ex) {
            log.warn("Redis idempotency lock acquire failed for userId={}; relying on DB uniqueness", userId, ex);
            return false;
        }
    }

    @Override
    public void releaseLock(Long userId, String idempotencyKey, String lockToken) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey(userId, idempotencyKey)), lockToken);
        } catch (DataAccessException ex) {
            log.warn("Redis idempotency lock release failed for userId={}", userId, ex);
        }
    }

    static String cacheKey(Long userId, String idempotencyKey) {
        return CACHE_KEY_PREFIX + userId + ":" + idempotencyKey;
    }

    static String lockKey(Long userId, String idempotencyKey) {
        return LOCK_KEY_PREFIX + userId + ":" + idempotencyKey;
    }

    private static DefaultRedisScript<Long> createReleaseLockScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                if redis.call('GET', KEYS[1]) == ARGV[1] then
                    return redis.call('DEL', KEYS[1])
                end
                return 0
                """);
        script.setResultType(Long.class);
        return script;
    }
}
