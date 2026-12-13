package com.aryan.expensetracker.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MoneyUtilsTest {

    @Test
    void normalizeRoundsHalfUpToScaleFour() {
        assertThat(MoneyUtils.normalize(new BigDecimal("10.12345")))
                .isEqualByComparingTo("10.1235");
        assertThat(MoneyUtils.normalize(new BigDecimal("10.12344")))
                .isEqualByComparingTo("10.1234");
        assertThat(MoneyUtils.normalize(new BigDecimal("42")))
                .isEqualTo(new BigDecimal("42.0000"));
    }

    @Test
    void requirePositiveRejectsNullZeroAndNegative() {
        assertThatThrownBy(() -> MoneyUtils.requirePositive(null, "amount"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MoneyUtils.requirePositive(BigDecimal.ZERO, "amount"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("amount");
        assertThatThrownBy(() -> MoneyUtils.requirePositive(new BigDecimal("-0.0001"), "amount"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requireNonNegativeAllowsZeroButRejectsNegative() {
        assertThat(MoneyUtils.requireNonNegative(BigDecimal.ZERO, "spent"))
                .isEqualTo(new BigDecimal("0.0000"));
        assertThatThrownBy(() -> MoneyUtils.requireNonNegative(new BigDecimal("-1"), "spent"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizeCurrencyHandlesDefaultsAndRejectsInvalidCodes() {
        assertThat(MoneyUtils.normalizeCurrency(null)).isEqualTo("INR");
        assertThat(MoneyUtils.normalizeCurrency("   ")).isEqualTo("INR");
        assertThat(MoneyUtils.normalizeCurrency(" usd ")).isEqualTo("USD");
        assertThatThrownBy(() -> MoneyUtils.normalizeCurrency("INVALID"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void percentageOfCalculatesUtilizationToTwoDecimals() {
        assertThat(MoneyUtils.percentageOf(new BigDecimal("800"), new BigDecimal("1000")))
                .isEqualByComparingTo("80.00");
        assertThat(MoneyUtils.percentageOf(new BigDecimal("1050"), new BigDecimal("1000")))
                .isEqualByComparingTo("105.00");
    }
}
