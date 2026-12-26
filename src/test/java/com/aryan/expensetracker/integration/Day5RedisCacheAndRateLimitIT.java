package com.aryan.expensetracker.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aryan.expensetracker.cache.CacheProperties;
import com.aryan.expensetracker.category.dto.CategoryResponse;
import com.aryan.expensetracker.category.dto.CreateCategoryRequest;
import com.aryan.expensetracker.category.dto.UpdateCategoryRequest;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.config.RedisConfig;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.CategoryRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import com.aryan.expensetracker.expense.dto.UpdateExpenseRequest;
import com.aryan.expensetracker.expense.service.ExpenseAnalyticsService;
import com.aryan.expensetracker.expense.service.ExpenseService;
import com.aryan.expensetracker.ratelimit.RateLimitDecision;
import com.aryan.expensetracker.ratelimit.RateLimitFilter;
import com.aryan.expensetracker.ratelimit.RateLimitProperties;
import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import com.aryan.expensetracker.ratelimit.RedisRateLimiter;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.UserPrincipal;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

/**
 * End-to-end Day 5 integration tests running against real MySQL 8.4 and real Redis 8.12:
 * verifies JSON cache serialization, jittered TTLs, 0-SQL cache hits, deterministic post-commit
 * eviction across month boundaries and category renames, stampede coalescing, and distributed
 * Lua Token Bucket rate limiting.
 */
@SpringBootTest(properties = {
    "spring.jpa.properties.hibernate.generate_statistics=true",
    "spring.jpa.show-sql=false",
    "logging.level.org.hibernate.SQL=WARN",
    "app.cache.enabled=true",
    "app.cache.summary-ttl=10m",
    "app.cache.summary-ttl-jitter=2m",
    "app.cache.stampede-lock-lease=3s",
    "app.cache.stampede-lock-wait-timeout=500ms",
    "app.rate-limit.enabled=true",
    "app.rate-limit.auth.capacity=3",
    "app.rate-limit.auth.window=60s",
    "app.rate-limit.expenses-write.capacity=4",
    "app.rate-limit.expenses-write.window=60s",
    "app.rate-limit.expenses-read.capacity=20",
    "app.rate-limit.expenses-read.window=60s"
})
@AutoConfigureMockMvc
class Day5RedisCacheAndRateLimitIT {

    private static final String USER1_EMAIL = "day5-it-primary@example.com";
    private static final String USER2_EMAIL = "day5-it-secondary@example.com";
    private static final String TEST_IP = "198.51.100.42";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private ExpenseAnalyticsService expenseAnalyticsService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private RedisCacheManager cacheManager;

    @Autowired
    private CacheProperties cacheProperties;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private User primaryUser;
    private User secondaryUser;
    private UserPrincipal primaryPrincipal;
    private UserPrincipal secondaryPrincipal;
    private Category systemCategory;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        cleanUpTestState();

        primaryUser = userRepository.saveAndFlush(new User(
                USER1_EMAIL, passwordEncoder.encode("StrongPass123!"), "Day5 Primary", Role.ROLE_USER));
        secondaryUser = userRepository.saveAndFlush(new User(
                USER2_EMAIL, passwordEncoder.encode("StrongPass123!"), "Day5 Secondary", Role.ROLE_USER));
        primaryPrincipal = UserPrincipal.fromUser(primaryUser);
        secondaryPrincipal = UserPrincipal.fromUser(secondaryUser);

        systemCategory = categoryRepository.findAllVisibleToUser(primaryUser.getId()).get(0);
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    @AfterEach
    void tearDown() {
        cleanUpTestState();
    }

    @Test
    void cacheAsideStoresJsonWithJitterSkipsDbOnHitAndEvictsDeterministicallyAcrossMonthsAndRenames() {
        CategoryResponse customCat = categoryService.createCategory(
                new CreateCategoryRequest("Specialty Coffee", "Pour over"), primaryPrincipal);

        ExpenseResponse decExpense1 = expenseService.createExpense(
                new CreateExpenseRequest(
                        systemCategory.getId(), new BigDecimal("250.00"), "INR",
                        "Dinner", "Bistro", LocalDate.of(2026, 12, 10), PaymentMethod.CARD),
                null, primaryPrincipal).body();
        ExpenseResponse decExpense2 = expenseService.createExpense(
                new CreateExpenseRequest(
                        customCat.id(), new BigDecimal("150.00"), "INR",
                        "Morning pour over", "Blue Tokai", LocalDate.of(2026, 12, 20), PaymentMethod.UPI),
                null, primaryPrincipal).body();

        // 1. Cold read: hits MySQL once, stores JSON in Redis with jittered TTL
        statistics.clear();
        MonthlyExpenseSummaryResponse missSummary = expenseAnalyticsService.getMonthlySummary(
                2026, 12, null, primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(missSummary.totalCount()).isEqualTo(2L);
        assertThat(missSummary.byCurrency().get(0).totalAmount()).isEqualByComparingTo("400.0000");

        String monthlyKey = "summary:v1:" + primaryUser.getId() + ":2026-12:monthly:ALL";
        String rawJson = stringRedisTemplate.opsForValue().get(monthlyKey);
        assertThat(rawJson)
                .isNotNull()
                .startsWith("{")
                .contains("\"startDate\":\"2026-12-01\"")
                .contains("MonthlyExpenseSummaryResponse");

        Long pttlMs = stringRedisTemplate.getExpire(monthlyKey, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertThat(pttlMs).isNotNull()
                .isGreaterThan(cacheProperties.summaryTtl().minusSeconds(10).toMillis())
                .isLessThanOrEqualTo(cacheProperties.summaryTtl().plus(cacheProperties.summaryTtlJitter()).toMillis());

        // Verify RedisCacheManager also serializes records as JSON
        Cache springCache = cacheManager.getCache(RedisConfig.SUMMARY_CACHE_NAME);
        assertThat(springCache).isNotNull();
        springCache.put("it-sample", missSummary);
        assertThat(springCache.get("it-sample", MonthlyExpenseSummaryResponse.class)).isEqualTo(missSummary);

        // 2. Warm read: zero MySQL statements and zero JDBC connection checkouts
        statistics.clear();
        MonthlyExpenseSummaryResponse hitSummary = expenseAnalyticsService.getMonthlySummary(
                2026, 12, null, primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isZero();
        assertThat(statistics.getConnectCount()).isZero();
        assertThat(hitSummary).isEqualTo(missSummary);

        // Warm category breakdown too
        statistics.clear();
        CategoryBreakdownResponse breakdownMiss = expenseAnalyticsService.getCategoryBreakdown(
                2026, 12, null, null, null, primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(breakdownMiss.totalCount()).isEqualTo(2L);

        statistics.clear();
        CategoryBreakdownResponse breakdownHit = expenseAnalyticsService.getCategoryBreakdown(
                2026, 12, null, null, null, primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isZero();
        assertThat(breakdownHit).isEqualTo(breakdownMiss);

        // 3. Create expense in 2026-12 -> deterministically evicts 2026-12 keys
        ExpenseResponse decExpense3 = expenseService.createExpense(
                new CreateExpenseRequest(
                        systemCategory.getId(), new BigDecimal("100.00"), "INR",
                        "Snacks", "Bakery", LocalDate.of(2026, 12, 21), PaymentMethod.CASH),
                null, primaryPrincipal).body();
        assertThat(stringRedisTemplate.hasKey(monthlyKey)).isFalse();
        assertThat(expenseAnalyticsService.getMonthlySummary(2026, 12, null, primaryPrincipal)
                .byCurrency().get(0).totalAmount()).isEqualByComparingTo("500.0000");

        // 4. Warm 2026-11 and 2026-12, then move decExpense3 from 2026-12 to 2026-11 -> evicts BOTH months
        expenseAnalyticsService.getMonthlySummary(2026, 11, null, primaryPrincipal);
        String novKey = "summary:v1:" + primaryUser.getId() + ":2026-11:monthly:ALL";
        assertThat(stringRedisTemplate.hasKey(novKey)).isTrue();
        assertThat(stringRedisTemplate.hasKey(monthlyKey)).isTrue();

        expenseService.updateExpense(
                decExpense3.id(),
                new UpdateExpenseRequest(
                        systemCategory.getId(), new BigDecimal("100.00"), "INR",
                        "Moved snacks", "Bakery", LocalDate.of(2026, 11, 15), PaymentMethod.CASH,
                        decExpense3.version()),
                primaryPrincipal);

        assertThat(stringRedisTemplate.hasKey(monthlyKey)).isFalse();
        assertThat(stringRedisTemplate.hasKey(novKey)).isFalse();
        assertThat(expenseAnalyticsService.getMonthlySummary(2026, 12, null, primaryPrincipal)
                .byCurrency().get(0).totalAmount()).isEqualByComparingTo("400.0000");
        assertThat(expenseAnalyticsService.getMonthlySummary(2026, 11, null, primaryPrincipal)
                .byCurrency().get(0).totalAmount()).isEqualByComparingTo("100.0000");

        // 5. Delete expense -> evicts 2026-11
        expenseService.deleteExpense(decExpense3.id(), primaryPrincipal);
        assertThat(stringRedisTemplate.hasKey(novKey)).isFalse();
        assertThat(expenseAnalyticsService.getMonthlySummary(2026, 11, null, primaryPrincipal)
                .totalCount()).isZero();

        // 6. Category rename -> evicts cached category breakdown so new name appears immediately
        expenseAnalyticsService.getCategoryBreakdown(2026, 12, null, null, null, primaryPrincipal);
        categoryService.updateCategory(
                customCat.id(),
                new UpdateCategoryRequest("Artisan Coffee", "Pour over", customCat.version()),
                primaryPrincipal);
        CategoryBreakdownResponse afterRename = expenseAnalyticsService.getCategoryBreakdown(
                2026, 12, null, null, null, primaryPrincipal);
        assertThat(afterRename.categories())
                .anyMatch(item -> item.categoryName().equals("Artisan Coffee"));
        assertThat(decExpense1.id()).isNotNull();
        assertThat(decExpense2.id()).isNotNull();
    }

    @Test
    void concurrentColdCacheRequestsCoalesceStampedeIntoSingleDatabaseLoad() throws Exception {
        expenseService.createExpense(
                new CreateExpenseRequest(
                        systemCategory.getId(), new BigDecimal("750.00"), "INR",
                        "Stampede seed", "Shop", LocalDate.of(2026, 12, 18), PaymentMethod.UPI),
                null, primaryPrincipal);

        String cacheKey = "summary:v1:" + primaryUser.getId() + ":2026-12:monthly:INR";
        stringRedisTemplate.delete(cacheKey);
        statistics.clear();

        int threadCount = 10;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        try {
            List<Future<MonthlyExpenseSummaryResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return expenseAnalyticsService.getMonthlySummary(2026, 12, "INR", primaryPrincipal);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<MonthlyExpenseSummaryResponse> future : futures) {
                MonthlyExpenseSummaryResponse res = future.get(10, TimeUnit.SECONDS);
                assertThat(res.byCurrency().get(0).totalAmount()).isEqualByComparingTo("750.0000");
            }
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void enforcesAuthAndUserExpenseRateLimitsAgainstRealRedisAndRefillsOverTime() throws Exception {
        // 1. Auth endpoint capacity = 3 per IP
        String loginPayload = "{\"email\":\"" + USER1_EMAIL + "\",\"password\":\"StrongPass123!\"}";
        for (int i = 1; i <= 3; i++) {
            mockMvc.perform(post("/api/v1/auth/login")
                            .with(req -> {
                                req.setRemoteAddr(TEST_IP);
                                return req;
                            })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(loginPayload))
                    .andExpect(status().isOk())
                    .andExpect(header().string(RateLimitFilter.HEADER_LIMIT, "3"))
                    .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, String.valueOf(3 - i)));
        }

        mockMvc.perform(post("/api/v1/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(TEST_IP);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginPayload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "0"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));

        // 2. Authenticated expense writes: user2 capacity = 4, while user1 remains unaffected
        String user2Token = jwtService.generateAccessToken(secondaryPrincipal, "sid-u2").token();
        String user1Token = jwtService.generateAccessToken(primaryPrincipal, "sid-u1").token();
        String expensePayload = """
                {
                  "categoryId": %d,
                  "amount": 50.00,
                  "currency": "INR",
                  "description": "Rate limit coffee",
                  "expenseDate": "2026-12-26",
                  "paymentMethod": "UPI"
                }
                """.formatted(systemCategory.getId());

        for (int i = 1; i <= 4; i++) {
            mockMvc.perform(post("/api/v1/expenses")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + user2Token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(expensePayload))
                    .andExpect(status().isCreated())
                    .andExpect(header().string(RateLimitFilter.HEADER_LIMIT, "4"))
                    .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, String.valueOf(4 - i)));
        }

        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expensePayload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));

        // Different authenticated user has independent bucket
        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(expensePayload))
                .andExpect(status().isCreated())
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "3"));

        // 3. Verify Redis Lua Token Bucket refills proportionally after time advances
        AtomicReference<Instant> currentInstant = new AtomicReference<>(Instant.parse("2026-12-26T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        RedisRateLimiter clockLimiter = new RedisRateLimiter(
                stringRedisTemplate,
                new RateLimitProperties(true, false, null, null, null),
                mutableClock,
                null);
        PolicyConfig refillPolicy = new PolicyConfig(2L, Duration.ofSeconds(10));

        assertThat(clockLimiter.tryConsume("it-refill", "u-clock", refillPolicy).allowed()).isTrue();
        assertThat(clockLimiter.tryConsume("it-refill", "u-clock", refillPolicy).allowed()).isTrue();
        RateLimitDecision blocked = clockLimiter.tryConsume("it-refill", "u-clock", refillPolicy);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfterSeconds()).isEqualTo(5L);

        // Advance 5 seconds -> 1 token refilled (rate = 2 tokens / 10s)
        currentInstant.set(currentInstant.get().plusSeconds(5));
        RateLimitDecision refilled = clockLimiter.tryConsume("it-refill", "u-clock", refillPolicy);
        assertThat(refilled.allowed()).isTrue();
        assertThat(refilled.remaining()).isZero();
    }

    private void cleanUpTestState() {
        jdbcTemplate.update(
                "DELETE e FROM expenses e JOIN users u ON u.id = e.user_id WHERE u.email IN (?, ?)",
                USER1_EMAIL, USER2_EMAIL);
        jdbcTemplate.update(
                "DELETE c FROM categories c JOIN users u ON u.id = c.user_id WHERE u.email IN (?, ?)",
                USER1_EMAIL, USER2_EMAIL);
        jdbcTemplate.update(
                "DELETE FROM users WHERE email IN (?, ?)",
                USER1_EMAIL, USER2_EMAIL);

        deleteKeysByPattern("summary:v1:*");
        deleteKeysByPattern("summary:lock:v1:*");
        deleteKeysByPattern("expenseSummaries::*");
        deleteKeysByPattern("ratelimit:v1:*");
    }

    private void deleteKeysByPattern(String pattern) {
        Set<String> keys = stringRedisTemplate.keys(pattern);
        if (keys != null && !keys.isEmpty()) {
            stringRedisTemplate.delete(keys);
        }
    }
}
