package com.aryan.expensetracker.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RedisRateLimiterTest {

    private StringRedisTemplate redisTemplate;
    private SimpleMeterRegistry meterRegistry;
    private Clock fixedClock;

    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        meterRegistry = new SimpleMeterRegistry();
        fixedClock = Clock.fixed(Instant.parse("2026-12-26T12:00:00Z"), ZoneOffset.UTC);
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesAllowedAndRejectedLuaScriptOutcomesWithRoundedSeconds() {
        RateLimitProperties props = new RateLimitProperties(true, false, null, null, null);
        RedisRateLimiter limiter = new RedisRateLimiter(redisTemplate, props, fixedClock, meterRegistry);
        PolicyConfig policy = new PolicyConfig(10L, Duration.ofMinutes(1));

        when(redisTemplate.execute(
                any(RedisScript.class),
                eq(List.of("ratelimit:v1:auth:ip:127.0.0.1")),
                eq("10"),
                eq("60000"),
                eq(String.valueOf(fixedClock.millis())),
                eq("120000")))
                .thenReturn(List.of(1L, 9L, 0L, 6000L))
                .thenReturn(List.of(0L, 0L, 6001L, 60000L));

        RateLimitDecision allowed = limiter.tryConsume("auth", "ip:127.0.0.1", policy);
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.enforced()).isTrue();
        assertThat(allowed.limit()).isEqualTo(10L);
        assertThat(allowed.remaining()).isEqualTo(9L);
        assertThat(allowed.retryAfterSeconds()).isZero();
        assertThat(allowed.resetAfterSeconds()).isEqualTo(6L);

        RateLimitDecision rejected = limiter.tryConsume("auth", "ip:127.0.0.1", policy);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.enforced()).isTrue();
        assertThat(rejected.remaining()).isZero();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(7L);
        assertThat(rejected.resetAfterSeconds()).isEqualTo(60L);

        assertThat(meterRegistry.get("rate.limit.requests")
                .tag("policy", "auth")
                .tag("outcome", "allowed")
                .counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("rate.limit.requests")
                .tag("policy", "auth")
                .tag("outcome", "rejected")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsOpenWhenRedisErrorsAndBypassesWhenDisabled() {
        RateLimitProperties enabledProps = new RateLimitProperties(true, false, null, null, null);
        RedisRateLimiter limiter = new RedisRateLimiter(redisTemplate, enabledProps, fixedClock, meterRegistry);
        PolicyConfig policy = new PolicyConfig(5L, Duration.ofMinutes(1));

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any(), any()))
                .thenThrow(new QueryTimeoutException("Redis down"));

        RateLimitDecision failOpen = limiter.tryConsume("expenses-write", "user:1", policy);
        assertThat(failOpen.allowed()).isTrue();
        assertThat(failOpen.enforced()).isFalse();
        assertThat(meterRegistry.get("rate.limit.requests")
                .tag("policy", "expenses-write")
                .tag("outcome", "error_fail_open")
                .counter().count()).isEqualTo(1.0);

        StringRedisTemplate untouchedTemplate = mock(StringRedisTemplate.class);
        RateLimitProperties disabledProps = new RateLimitProperties(false, false, null, null, null);
        RedisRateLimiter disabledLimiter = new RedisRateLimiter(untouchedTemplate, disabledProps, fixedClock, meterRegistry);
        RateLimitDecision bypassed = disabledLimiter.tryConsume("auth", "ip:127.0.0.1", policy);
        assertThat(bypassed.allowed()).isTrue();
        assertThat(bypassed.enforced()).isFalse();
        verifyNoInteractions(untouchedTemplate);
    }
}
