package com.aryan.expensetracker.ratelimit;

import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis-backed distributed Token Bucket rate limiter implemented with an atomic Lua script.
 *
 * <p>Uses scaled integer arithmetic ({@code maxUnits = capacity * windowMs}) to prevent
 * floating-point refill drift and fails open on transient Redis outages to preserve API availability.
 */
@Component
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    static final String KEY_PREFIX = "ratelimit:v1:";
    private static final long MIN_TTL_MS = 1000L;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT = createTokenBucketScript();

    private final StringRedisTemplate redisTemplate;
    private final RateLimitProperties properties;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    @Autowired
    public RedisRateLimiter(
            StringRedisTemplate redisTemplate,
            RateLimitProperties properties,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(redisTemplate, properties, Clock.systemUTC(), meterRegistryProvider.getIfAvailable());
    }

    public RedisRateLimiter(
            StringRedisTemplate redisTemplate,
            RateLimitProperties properties,
            Clock clock,
            MeterRegistry meterRegistry) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.meterRegistry = meterRegistry;
    }

    @Override
    public RateLimitDecision tryConsume(String policyName, String subject, PolicyConfig policy) {
        Objects.requireNonNull(policyName, "policyName must not be null");
        Objects.requireNonNull(subject, "subject must not be null");
        Objects.requireNonNull(policy, "policy must not be null");

        if (!properties.isEnabled()) {
            return RateLimitDecision.bypassed(policy.capacity());
        }

        long capacity = policy.capacity();
        long windowMs = Math.max(1L, policy.window().toMillis());
        long nowMs = clock.millis();
        long ttlMs = Math.max(windowMs * 2L, MIN_TTL_MS);
        String key = rateLimitKey(policyName, subject);

        try {
            List<?> raw = redisTemplate.execute(
                    TOKEN_BUCKET_SCRIPT,
                    List.of(key),
                    String.valueOf(capacity),
                    String.valueOf(windowMs),
                    String.valueOf(nowMs),
                    String.valueOf(ttlMs));

            if (raw == null || raw.size() < 4) {
                log.warn("Unexpected null/short response from Redis rate-limit script for key={}; failing open", key);
                recordOutcome(policyName, "error_fail_open");
                return RateLimitDecision.bypassed(capacity);
            }

            boolean allowed = toLong(raw.get(0)) == 1L;
            long remaining = Math.max(0L, toLong(raw.get(1)));
            long retryAfterMs = Math.max(0L, toLong(raw.get(2)));
            long resetAfterMs = Math.max(0L, toLong(raw.get(3)));

            long retryAfterSeconds = allowed ? 0L : Math.max(1L, ceilSeconds(retryAfterMs));
            long resetAfterSeconds = ceilSeconds(resetAfterMs);

            recordOutcome(policyName, allowed ? "allowed" : "rejected");
            return new RateLimitDecision(allowed, true, capacity, remaining, retryAfterSeconds, resetAfterSeconds);
        } catch (DataAccessException ex) {
            log.warn("Redis rate-limit check failed for policy={} subject={}; failing open", policyName, subject, ex);
            recordOutcome(policyName, "error_fail_open");
            return RateLimitDecision.bypassed(capacity);
        }
    }

    static String rateLimitKey(String policyName, String subject) {
        return KEY_PREFIX + policyName + ":" + subject;
    }

    private static long ceilSeconds(long millis) {
        if (millis <= 0L) {
            return 0L;
        }
        return (millis + 999L) / 1000L;
    }

    private static long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value != null) {
            return Long.parseLong(value.toString());
        }
        return 0L;
    }

    private void recordOutcome(String policyName, String outcome) {
        if (meterRegistry != null) {
            meterRegistry.counter("rate.limit.requests", "policy", policyName, "outcome", outcome).increment();
        }
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> createTokenBucketScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local key = KEYS[1]
                local capacity = tonumber(ARGV[1])
                local windowMs = tonumber(ARGV[2])
                local nowMs = tonumber(ARGV[3])
                local ttlMs = tonumber(ARGV[4])

                local maxUnits = capacity * windowMs
                local cost = windowMs

                local values = redis.call('HMGET', key, 'units', 'lastMs')
                local currentUnits = tonumber(values[1])
                local lastMs = tonumber(values[2])

                if currentUnits == nil or lastMs == nil then
                    currentUnits = maxUnits
                    lastMs = nowMs
                else
                    local elapsed = nowMs - lastMs
                    if elapsed > 0 then
                        local refilled = elapsed * capacity
                        currentUnits = math.min(maxUnits, currentUnits + refilled)
                        lastMs = nowMs
                    end
                end

                local allowed = 0
                local retryAfterMs = 0

                if currentUnits >= cost then
                    allowed = 1
                    currentUnits = currentUnits - cost
                else
                    allowed = 0
                    local deficit = cost - currentUnits
                    retryAfterMs = math.floor((deficit + capacity - 1) / capacity)
                end

                local remaining = math.floor(currentUnits / cost)
                local fullDeficit = maxUnits - currentUnits
                local resetAfterMs = math.floor((fullDeficit + capacity - 1) / capacity)

                redis.call('HSET', key,
                    'units', string.format('%.0f', currentUnits),
                    'lastMs', string.format('%.0f', lastMs))
                redis.call('PEXPIRE', key, ttlMs)

                return { allowed, remaining, retryAfterMs, resetAfterMs }
                """);
        script.setResultType(List.class);
        return script;
    }
}
