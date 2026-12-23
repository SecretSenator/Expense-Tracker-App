package com.aryan.expensetracker.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.idempotency.IdempotencyCache.CachedEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class RedisIdempotencyCacheTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ObjectMapper objectMapper;
    private RedisIdempotencyCache cache;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        cache = new RedisIdempotencyCache(redisTemplate, objectMapper);
    }

    @Test
    void putsAndReadsJsonCachedEntry() throws Exception {
        CachedEntry entry = new CachedEntry(
                "POST",
                "/api/v1/expenses",
                "hash-123",
                201,
                "{\"id\":42}",
                Instant.parse("2026-12-23T12:00:00Z"));
        Duration ttl = Duration.ofHours(24);

        cache.put(7L, "idem-1", entry, ttl);
        String expectedJson = objectMapper.writeValueAsString(entry);
        verify(valueOps).set("idempotency:v1:7:idem-1", expectedJson, ttl);

        when(valueOps.get("idempotency:v1:7:idem-1")).thenReturn(expectedJson);
        Optional<CachedEntry> found = cache.get(7L, "idem-1");
        assertThat(found).contains(entry);
    }

    @Test
    @SuppressWarnings("unchecked")
    void acquiresAndReleasesLockAtomicallyAndDegradesOnRedisErrors() {
        Duration lease = Duration.ofSeconds(10);
        when(valueOps.setIfAbsent("idempotency:lock:v1:7:idem-1", "tok-1", lease))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);

        assertThat(cache.tryAcquireLock(7L, "idem-1", "tok-1", lease)).isTrue();
        assertThat(cache.tryAcquireLock(7L, "idem-1", "tok-1", lease)).isFalse();

        cache.releaseLock(7L, "idem-1", "tok-1");
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("idempotency:lock:v1:7:idem-1")), eq("tok-1"));

        // Redis outages degrade gracefully without throwing
        when(valueOps.get("idempotency:v1:7:idem-1")).thenThrow(new QueryTimeoutException("Redis down"));
        assertThat(cache.get(7L, "idem-1")).isEmpty();

        doThrow(new QueryTimeoutException("Redis down")).when(valueOps).set(any(), any(), any(Duration.class));
        cache.put(7L, "idem-1", new CachedEntry("POST", "/api/v1/expenses", "h", 201, "{}", Instant.now()), lease);
    }
}
