package com.aryan.expensetracker.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CurrencySummaryResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class RedisExpenseSummaryCacheTest {

    private RedisTemplate<String, Object> redisTemplate;
    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, Object> objectValueOps;
    private ValueOperations<String, String> stringValueOps;
    private SetOperations<String, String> setOps;
    private SimpleMeterRegistry meterRegistry;
    private RedisExpenseSummaryCache cache;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(RedisTemplate.class);
        stringRedisTemplate = mock(StringRedisTemplate.class);
        objectValueOps = mock(ValueOperations.class);
        stringValueOps = mock(ValueOperations.class);
        setOps = mock(SetOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(objectValueOps);
        when(stringRedisTemplate.opsForValue()).thenReturn(stringValueOps);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOps);

        meterRegistry = new SimpleMeterRegistry();
        CacheProperties properties = new CacheProperties(
                true,
                Duration.ofMinutes(10),
                Duration.ofMinutes(2),
                Duration.ofSeconds(3),
                Duration.ofMillis(80));
        cache = new RedisExpenseSummaryCache(redisTemplate, stringRedisTemplate, properties, meterRegistry);
    }

    @Test
    void cacheHitReturnsCachedSummaryWithoutInvokingLoader() {
        MonthlyExpenseSummaryResponse cached = sampleMonthlySummary();
        String expectedKey = "summary:v1:1:2026-12:monthly:ALL";
        when(objectValueOps.get(expectedKey)).thenReturn(cached);

        AtomicInteger dbCalls = new AtomicInteger();
        MonthlyExpenseSummaryResponse result = cache.getOrLoadMonthlySummary(
                1L,
                YearMonth.of(2026, 12),
                null,
                () -> {
                    dbCalls.incrementAndGet();
                    return cached;
                });

        assertThat(result).isEqualTo(cached);
        assertThat(dbCalls.get()).isZero();
        verify(stringValueOps, never()).setIfAbsent(any(), any(), any(Duration.class));
        assertThat(meterRegistry.get("cache.summary.requests")
                .tag("type", "monthly")
                .tag("outcome", "hit")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void cacheMissAcquiresLockLoadsStoresWithJitterAndIndexesKeys() {
        MonthlyExpenseSummaryResponse loaded = sampleMonthlySummary();
        String expectedKey = "summary:v1:1:2026-12:monthly:INR";
        String expectedLockKey = "summary:lock:v1:" + expectedKey;

        when(objectValueOps.get(expectedKey)).thenReturn(null);
        when(stringValueOps.setIfAbsent(eq(expectedLockKey), any(), eq(Duration.ofSeconds(3))))
                .thenReturn(Boolean.TRUE);

        MonthlyExpenseSummaryResponse result = cache.getOrLoadMonthlySummary(
                1L, YearMonth.of(2026, 12), "INR", () -> loaded);

        assertThat(result).isEqualTo(loaded);

        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(objectValueOps).set(eq(expectedKey), eq(loaded), ttlCaptor.capture());
        assertThat(ttlCaptor.getValue()).isBetween(Duration.ofMinutes(10), Duration.ofMinutes(12));

        verify(setOps).add("summary:v1:idx:1:2026-12", expectedKey);
        verify(setOps).add("summary:v1:idx:user:1", expectedKey);
        verify(stringRedisTemplate).execute(any(RedisScript.class), eq(List.of(expectedLockKey)), any());
    }

    @Test
    void stampedeContenderCoalescesWhenWinnerPopulatesCache() {
        MonthlyExpenseSummaryResponse populatedByWinner = sampleMonthlySummary();
        String expectedKey = "summary:v1:1:2026-12:monthly:ALL";
        String expectedLockKey = "summary:lock:v1:" + expectedKey;

        when(objectValueOps.get(expectedKey)).thenReturn(null, populatedByWinner);
        when(stringValueOps.setIfAbsent(eq(expectedLockKey), any(), eq(Duration.ofSeconds(3))))
                .thenReturn(Boolean.FALSE);

        AtomicInteger dbCalls = new AtomicInteger();
        MonthlyExpenseSummaryResponse result = cache.getOrLoadMonthlySummary(
                1L,
                YearMonth.of(2026, 12),
                null,
                () -> {
                    dbCalls.incrementAndGet();
                    return populatedByWinner;
                });

        assertThat(result).isEqualTo(populatedByWinner);
        assertThat(dbCalls.get()).isZero();
        assertThat(meterRegistry.get("cache.summary.requests")
                .tag("outcome", "coalesced_hit")
                .counter().count()).isEqualTo(1.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void tracksCustomRangeMonthsAndEvictsDeterministically() {
        CategoryBreakdownResponse rangeBreakdown = new CategoryBreakdownResponse(
                LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10), 0L, List.of());
        String rangeKey = "summary:v1:1:range:2026-10-15:2026-12-10:categories:ALL";

        when(objectValueOps.get(rangeKey)).thenReturn(null);
        when(stringValueOps.setIfAbsent(eq("summary:lock:v1:" + rangeKey), any(), any(Duration.class)))
                .thenReturn(Boolean.TRUE);

        cache.getOrLoadCategoryBreakdown(
                1L, LocalDate.of(2026, 10, 15), LocalDate.of(2026, 12, 10), null, () -> rangeBreakdown);

        verify(setOps).add("summary:v1:idx:1:2026-10", rangeKey);
        verify(setOps).add("summary:v1:idx:1:2026-11", rangeKey);
        verify(setOps).add("summary:v1:idx:1:2026-12", rangeKey);
        verify(setOps).add("summary:v1:idx:user:1", rangeKey);

        // Wide multi-year range (> 24 months) routes to user-wide index instead of per-month loop
        String wideKey = "summary:v1:1:range:2020-01-01:2026-12-31:categories:ALL";
        when(objectValueOps.get(wideKey)).thenReturn(null);
        when(stringValueOps.setIfAbsent(eq("summary:lock:v1:" + wideKey), any(), any(Duration.class)))
                .thenReturn(Boolean.TRUE);

        cache.getOrLoadCategoryBreakdown(
                1L, LocalDate.of(2020, 1, 1), LocalDate.of(2026, 12, 31), null, () -> rangeBreakdown);
        verify(setOps).add("summary:v1:idx:user-wide:1", wideKey);

        // Evict month runs atomic Lua script on both month index and user-wide index
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("summary:v1:idx:1:2026-12"))))
                .thenReturn(2L);
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("summary:v1:idx:user-wide:1"))))
                .thenReturn(1L);

        cache.evictForUserMonth(1L, YearMonth.of(2026, 12));
        verify(stringRedisTemplate).execute(any(RedisScript.class), eq(List.of("summary:v1:idx:1:2026-12")));
        verify(stringRedisTemplate).execute(any(RedisScript.class), eq(List.of("summary:v1:idx:user-wide:1")));

        cache.evictAllForUser(1L);
        verify(stringRedisTemplate).execute(any(RedisScript.class), eq(List.of("summary:v1:idx:user:1")));
    }

    @Test
    void degradesGracefullyToDbWhenRedisThrows() {
        MonthlyExpenseSummaryResponse fallback = sampleMonthlySummary();
        when(objectValueOps.get(any())).thenThrow(new QueryTimeoutException("Redis unreachable"));
        when(stringValueOps.setIfAbsent(any(), any(), any(Duration.class)))
                .thenThrow(new QueryTimeoutException("Redis unreachable"));

        MonthlyExpenseSummaryResponse result = cache.getOrLoadMonthlySummary(
                1L, YearMonth.of(2026, 12), null, () -> fallback);

        assertThat(result).isEqualTo(fallback);
    }

    private static MonthlyExpenseSummaryResponse sampleMonthlySummary() {
        return new MonthlyExpenseSummaryResponse(
                2026,
                12,
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                1L,
                List.of(new CurrencySummaryResponse(
                        "INR",
                        1L,
                        new BigDecimal("250.0000"),
                        new BigDecimal("250.0000"),
                        new BigDecimal("250.0000"),
                        new BigDecimal("250.0000"))));
    }
}
