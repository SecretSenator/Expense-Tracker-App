package com.aryan.expensetracker.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.aryan.expensetracker.cache.CacheProperties;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownItemResponse;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CurrencySummaryResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.cache.support.NullValue;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;

class RedisConfigSerializationTest {

    private final GenericJackson2JsonRedisSerializer serializer = RedisConfig.createRedisJsonSerializer();

    @Test
    void serializesAndDeserializesSummaryRecordsAsReadableJsonWithJavaTimeAndBigDecimal() {
        MonthlyExpenseSummaryResponse monthly = new MonthlyExpenseSummaryResponse(
                2026,
                12,
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                3L,
                List.of(
                        new CurrencySummaryResponse(
                                "INR",
                                2L,
                                new BigDecimal("750.5000"),
                                new BigDecimal("375.2500"),
                                new BigDecimal("250.0000"),
                                new BigDecimal("500.5000")),
                        new CurrencySummaryResponse(
                                "USD",
                                1L,
                                new BigDecimal("20.0000"),
                                new BigDecimal("20.0000"),
                                new BigDecimal("20.0000"),
                                new BigDecimal("20.0000"))));

        byte[] bytes = serializer.serialize(monthly);
        assertThat(bytes).isNotNull();
        // Verify JSON output (never Java binary serialization 0xAC 0xED)
        assertThat(bytes[0]).isEqualTo((byte) '{');

        String json = new String(bytes, StandardCharsets.UTF_8);
        assertThat(json)
                .contains("\"startDate\":\"2026-12-01\"")
                .contains("\"endDate\":\"2026-12-31\"")
                .contains("MonthlyExpenseSummaryResponse");

        Object restored = serializer.deserialize(bytes);
        assertThat(restored).isInstanceOf(MonthlyExpenseSummaryResponse.class);
        MonthlyExpenseSummaryResponse restoredMonthly = (MonthlyExpenseSummaryResponse) restored;
        assertThat(restoredMonthly.year()).isEqualTo(2026);
        assertThat(restoredMonthly.byCurrency()).hasSize(2);
        assertThat(restoredMonthly.byCurrency().get(0).totalAmount()).isEqualByComparingTo("750.5000");
    }

    @Test
    void handlesImmutableStreamListsEmptyListsAndNullValue() {
        MonthlyExpenseSummaryResponse emptyMonthly = new MonthlyExpenseSummaryResponse(
                2026, 11, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), 0L, List.of());

        Object restoredEmpty = serializer.deserialize(serializer.serialize(emptyMonthly));
        assertThat(restoredEmpty).isEqualTo(emptyMonthly);

        CategoryBreakdownResponse breakdown = new CategoryBreakdownResponse(
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                3L,
                List.of(
                        new CategoryBreakdownItemResponse(
                                1L, "Food & Dining", "INR", 1L,
                                new BigDecimal("100.0000"), new BigDecimal("33.33")),
                        new CategoryBreakdownItemResponse(
                                2L, "Travel", "INR", 1L,
                                new BigDecimal("100.0000"), new BigDecimal("33.33")),
                        new CategoryBreakdownItemResponse(
                                3L, "Other", "INR", 1L,
                                new BigDecimal("100.0000"), new BigDecimal("33.34")))
                        .stream()
                        .toList());

        Object restoredBreakdown = serializer.deserialize(serializer.serialize(breakdown));
        assertThat(restoredBreakdown).isEqualTo(breakdown);

        Object restoredNullValue = serializer.deserialize(serializer.serialize(NullValue.INSTANCE));
        assertThat(restoredNullValue).isInstanceOf(NullValue.class);
    }

    @Test
    void computesJitteredTtlWithinConfiguredBounds() {
        CacheProperties properties = new CacheProperties(
                true,
                Duration.ofMinutes(10),
                Duration.ofMinutes(2),
                Duration.ofSeconds(3),
                Duration.ofMillis(250));

        for (int i = 0; i < 50; i++) {
            Duration ttl = properties.nextJitteredSummaryTtl();
            assertThat(ttl).isBetween(Duration.ofMinutes(10), Duration.ofMinutes(12));
        }

        CacheProperties noJitter = new CacheProperties(
                true,
                Duration.ofMinutes(5),
                Duration.ZERO,
                Duration.ofSeconds(3),
                Duration.ofMillis(250));
        assertThat(noJitter.nextJitteredSummaryTtl()).isEqualTo(Duration.ofMinutes(5));
    }
}
