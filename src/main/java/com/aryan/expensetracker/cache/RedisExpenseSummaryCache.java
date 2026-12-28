package com.aryan.expensetracker.cache;

import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link ExpenseSummaryCache} combining:
 * <ul>
 *   <li>Jackson JSON serialization under {@code summary:v1:{userId}:{yyyy-MM}:...} keys</li>
 *   <li>Randomized TTL jitter ({@link CacheProperties#nextJitteredSummaryTtl()}) to prevent cache avalanches</li>
 *   <li>Per-key Redis {@code SET NX PX} stampede coalescing with graceful DB fallback</li>
 *   <li>Scan-free deterministic eviction via per-month and per-user Lua index sets</li>
 * </ul>
 */
@Component
public class RedisExpenseSummaryCache implements ExpenseSummaryCache {

    private static final Logger log = LoggerFactory.getLogger(RedisExpenseSummaryCache.class);

    static final String KEY_PREFIX = "summary:v1:";
    static final String INDEX_PREFIX = "summary:v1:idx:";
    static final String LOCK_PREFIX = "summary:lock:v1:";
    private static final int MAX_INDEXED_CUSTOM_MONTHS = 24;
    private static final long LOCK_POLL_INTERVAL_MS = 15L;
    private static final long INDEX_TTL_BUFFER_SECONDS = 60L;

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = createReleaseLockScript();
    private static final DefaultRedisScript<Long> EVICT_INDEX_SET_SCRIPT = createEvictIndexSetScript();

    private final RedisTemplate<String, Object> redisTemplate;
    private final StringRedisTemplate stringRedisTemplate;
    private final CacheProperties properties;
    private final MeterRegistry meterRegistry;

    @Autowired
    public RedisExpenseSummaryCache(
            RedisTemplate<String, Object> redisTemplate,
            StringRedisTemplate stringRedisTemplate,
            CacheProperties properties,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(redisTemplate, stringRedisTemplate, properties, meterRegistryProvider.getIfAvailable());
    }

    public RedisExpenseSummaryCache(
            RedisTemplate<String, Object> redisTemplate,
            StringRedisTemplate stringRedisTemplate,
            CacheProperties properties,
            MeterRegistry meterRegistry) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.stringRedisTemplate = Objects.requireNonNull(stringRedisTemplate, "stringRedisTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.meterRegistry = meterRegistry;
    }

    @Override
    public MonthlyExpenseSummaryResponse getOrLoadMonthlySummary(
            Long userId,
            YearMonth period,
            String currency,
            Supplier<MonthlyExpenseSummaryResponse> loader) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(loader, "loader must not be null");

        String cacheKey = monthlySummaryKey(userId, period, currency);
        List<String> indexKeys = List.of(monthIndexKey(userId, period), userIndexKey(userId));
        return getOrLoad(cacheKey, "monthly", MonthlyExpenseSummaryResponse.class, indexKeys, loader);
    }

    @Override
    public CategoryBreakdownResponse getOrLoadCategoryBreakdown(
            Long userId,
            LocalDate startDate,
            LocalDate endDate,
            String currency,
            Supplier<CategoryBreakdownResponse> loader) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(startDate, "startDate must not be null");
        Objects.requireNonNull(endDate, "endDate must not be null");
        Objects.requireNonNull(loader, "loader must not be null");

        Optional<YearMonth> exactMonth = resolveExactCalendarMonth(startDate, endDate);
        String cacheKey = exactMonth
                .map(ym -> categoryMonthKey(userId, ym, currency))
                .orElseGet(() -> categoryRangeKey(userId, startDate, endDate, currency));

        List<String> indexKeys = resolveCategoryIndexKeys(userId, startDate, endDate, exactMonth);
        return getOrLoad(cacheKey, "categories", CategoryBreakdownResponse.class, indexKeys, loader);
    }

    @Override
    public void evictForUserMonth(Long userId, YearMonth period) {
        if (userId == null || period == null || !properties.isEnabled()) {
            return;
        }
        long evicted = 0L;
        evicted += evictIndexSet(monthIndexKey(userId, period));
        evicted += evictIndexSet(userWideRangeIndexKey(userId));
        recordEviction(evicted);
    }

    @Override
    public void evictAllForUser(Long userId) {
        if (userId == null || !properties.isEnabled()) {
            return;
        }
        long evicted = evictIndexSet(userIndexKey(userId));
        evictIndexSet(userWideRangeIndexKey(userId));
        recordEviction(evicted);
    }

    private <T> T getOrLoad(
            String cacheKey,
            String metricType,
            Class<T> responseType,
            List<String> indexKeys,
            Supplier<T> loader) {
        if (!properties.isEnabled()) {
            recordRequest(metricType, "bypass");
            return loader.get();
        }

        Optional<T> initialHit = readFromCache(cacheKey, responseType);
        if (initialHit.isPresent()) {
            recordRequest(metricType, "hit");
            return initialHit.get();
        }

        String lockKey = lockKey(cacheKey);
        String lockToken = UUID.randomUUID().toString();
        boolean lockAcquired = tryAcquireStampedeLock(lockKey, lockToken);

        if (lockAcquired) {
            try {
                Optional<T> postLockHit = readFromCache(cacheKey, responseType);
                if (postLockHit.isPresent()) {
                    recordRequest(metricType, "coalesced_hit");
                    return postLockHit.get();
                }

                recordRequest(metricType, "miss");
                T loaded = loader.get();
                writeToCache(cacheKey, loaded, indexKeys);
                return loaded;
            } finally {
                releaseStampedeLock(lockKey, lockToken);
            }
        }

        Optional<T> coalesced = awaitWinnerCachePopulation(cacheKey, responseType);
        if (coalesced.isPresent()) {
            recordRequest(metricType, "coalesced_hit");
            return coalesced.get();
        }

        recordRequest(metricType, "miss");
        T loaded = loader.get();
        writeToCache(cacheKey, loaded, indexKeys);
        return loaded;
    }

    private <T> Optional<T> readFromCache(String cacheKey, Class<T> responseType) {
        try {
            Object raw = redisTemplate.opsForValue().get(cacheKey);
            if (responseType.isInstance(raw)) {
                return Optional.of(responseType.cast(raw));
            }
            if (raw != null) {
                log.warn("Unexpected cached type {} for key {}; ignoring entry", raw.getClass().getName(), cacheKey);
            }
            return Optional.empty();
        } catch (DataAccessException | SerializationException ex) {
            log.warn("Redis summary cache read failed for key={}; falling back to MySQL", cacheKey, ex);
            return Optional.empty();
        }
    }

    private void writeToCache(String cacheKey, Object value, List<String> indexKeys) {
        if (value == null) {
            return;
        }
        try {
            Duration ttl = properties.nextJitteredSummaryTtl();
            redisTemplate.opsForValue().set(cacheKey, value, ttl);

            Duration indexTtl = properties.summaryTtl()
                    .plus(properties.summaryTtlJitter())
                    .plusSeconds(INDEX_TTL_BUFFER_SECONDS);
            for (String indexKey : indexKeys) {
                stringRedisTemplate.opsForSet().add(indexKey, cacheKey);
                stringRedisTemplate.expire(indexKey, indexTtl);
            }
        } catch (DataAccessException | SerializationException ex) {
            log.warn("Redis summary cache write failed for key={}; DB remains authoritative", cacheKey, ex);
        }
    }

    private boolean tryAcquireStampedeLock(String lockKey, String lockToken) {
        try {
            Boolean acquired = stringRedisTemplate.opsForValue()
                    .setIfAbsent(lockKey, lockToken, properties.stampedeLockLease());
            return Boolean.TRUE.equals(acquired);
        } catch (DataAccessException ex) {
            log.warn("Redis stampede lock acquisition failed for key={}; degrading to direct DB load", lockKey, ex);
            return false;
        }
    }

    private void releaseStampedeLock(String lockKey, String lockToken) {
        try {
            stringRedisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), lockToken);
        } catch (DataAccessException ex) {
            log.debug("Redis stampede lock release failed for key={}", lockKey, ex);
        }
    }

    private <T> Optional<T> awaitWinnerCachePopulation(String cacheKey, Class<T> responseType) {
        long deadlineNanos = System.nanoTime() + properties.stampedeLockWaitTimeout().toNanos();
        while (System.nanoTime() < deadlineNanos && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(LOCK_POLL_INTERVAL_MS);
            Optional<T> hit = readFromCache(cacheKey, responseType);
            if (hit.isPresent()) {
                return hit;
            }
        }
        return readFromCache(cacheKey, responseType);
    }

    private long evictIndexSet(String indexKey) {
        try {
            Long deleted = stringRedisTemplate.execute(EVICT_INDEX_SET_SCRIPT, List.of(indexKey));
            return deleted != null ? deleted : 0L;
        } catch (DataAccessException ex) {
            log.warn("Redis summary cache eviction failed for indexKey={}", indexKey, ex);
            return 0L;
        }
    }

    private List<String> resolveCategoryIndexKeys(
            Long userId,
            LocalDate startDate,
            LocalDate endDate,
            Optional<YearMonth> exactMonth) {
        List<String> keys = new ArrayList<>();
        keys.add(userIndexKey(userId));
        if (exactMonth.isPresent()) {
            keys.add(monthIndexKey(userId, exactMonth.get()));
            return keys;
        }

        YearMonth startYm = YearMonth.from(startDate);
        YearMonth endYm = YearMonth.from(endDate);
        long monthCount = ChronoUnit.MONTHS.between(startYm, endYm) + 1L;
        if (monthCount <= MAX_INDEXED_CUSTOM_MONTHS) {
            for (YearMonth cursor = startYm; !cursor.isAfter(endYm); cursor = cursor.plusMonths(1)) {
                keys.add(monthIndexKey(userId, cursor));
            }
        } else {
            keys.add(userWideRangeIndexKey(userId));
        }
        return keys;
    }

    private static Optional<YearMonth> resolveExactCalendarMonth(LocalDate startDate, LocalDate endDate) {
        YearMonth startMonth = YearMonth.from(startDate);
        if (startDate.getDayOfMonth() == 1 && endDate.equals(startMonth.atEndOfMonth())) {
            return Optional.of(startMonth);
        }
        return Optional.empty();
    }

    static String monthlySummaryKey(Long userId, YearMonth period, String currency) {
        return KEY_PREFIX + userId + ":" + period + ":monthly:" + currencyScope(currency);
    }

    static String categoryMonthKey(Long userId, YearMonth period, String currency) {
        return KEY_PREFIX + userId + ":" + period + ":categories:" + currencyScope(currency);
    }

    static String categoryRangeKey(Long userId, LocalDate startDate, LocalDate endDate, String currency) {
        return KEY_PREFIX + userId + ":range:" + startDate + ":" + endDate + ":categories:" + currencyScope(currency);
    }

    static String monthIndexKey(Long userId, YearMonth period) {
        return INDEX_PREFIX + userId + ":" + period;
    }

    static String userIndexKey(Long userId) {
        return INDEX_PREFIX + "user:" + userId;
    }

    static String userWideRangeIndexKey(Long userId) {
        return INDEX_PREFIX + "user-wide:" + userId;
    }

    static String lockKey(String cacheKey) {
        return LOCK_PREFIX + cacheKey;
    }

    private static String currencyScope(String currency) {
        return (currency == null || currency.isBlank()) ? "ALL" : currency;
    }

    private void recordRequest(String cacheType, String outcome) {
        if (meterRegistry != null) {
            meterRegistry.counter("cache.summary.requests", "type", cacheType, "outcome", outcome).increment();
        }
    }

    private void recordEviction(long count) {
        if (meterRegistry != null && count > 0) {
            meterRegistry.counter("cache.summary.evictions").increment(count);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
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

    private static DefaultRedisScript<Long> createEvictIndexSetScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local members = redis.call('SMEMBERS', KEYS[1])
                local count = #members
                for i = 1, count, 500 do
                    local last = math.min(i + 499, count)
                    redis.call('DEL', unpack(members, i, last))
                end
                redis.call('DEL', KEYS[1])
                return count
                """);
        script.setResultType(Long.class);
        return script;
    }
}
