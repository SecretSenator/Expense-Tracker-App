package com.aryan.expensetracker.common.util;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Locale;

/**
 * Financial arithmetic and currency normalization utilities using {@link BigDecimal}.
 * All monetary amounts persist at scale 4 with {@link RoundingMode#HALF_UP}.
 */
public final class MoneyUtils {

    public static final int MONEY_SCALE = 4;
    public static final RoundingMode ROUNDING_MODE = RoundingMode.HALF_UP;
    public static final String DEFAULT_CURRENCY = "INR";
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private MoneyUtils() {
    }

    /**
     * Normalizes a monetary value to canonical scale 4 using HALF_UP rounding.
     */
    public static BigDecimal normalize(BigDecimal amount) {
        if (amount == null) {
            throw new IllegalArgumentException("Monetary amount must not be null");
        }
        return amount.setScale(MONEY_SCALE, ROUNDING_MODE);
    }

    /**
     * Normalizes a monetary value and validates that it is strictly positive (&gt; 0).
     */
    public static BigDecimal requirePositive(BigDecimal amount, String fieldName) {
        BigDecimal normalized = normalize(amount);
        if (normalized.signum() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be greater than zero");
        }
        return normalized;
    }

    /**
     * Normalizes a monetary value and validates that it is non-negative (&gt;= 0).
     */
    public static BigDecimal requireNonNegative(BigDecimal amount, String fieldName) {
        BigDecimal normalized = normalize(amount);
        if (normalized.signum() < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return normalized;
    }

    /**
     * Validates and upper-cases an ISO-4217 3-letter currency code.
     */
    public static String normalizeCurrency(String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            return DEFAULT_CURRENCY;
        }
        String normalized = currencyCode.trim().toUpperCase(Locale.ROOT);
        Currency.getInstance(normalized);
        return normalized;
    }

    /**
     * Validates an ISO-4217 currency code, translating invalid codes into HTTP 400 domain errors.
     */
    public static String requireValidCurrency(String currencyCode) {
        try {
            return normalizeCurrency(currencyCode);
        } catch (IllegalArgumentException ex) {
            throw new BusinessValidationException("Unsupported ISO-4217 currency code: " + currencyCode);
        }
    }

    /**
     * Computes {@code (part / total) * 100} rounded to 2 decimal places for budget threshold checks.
     */
    public static BigDecimal percentageOf(BigDecimal part, BigDecimal total) {
        BigDecimal safePart = requireNonNegative(part, "part");
        BigDecimal safeTotal = requirePositive(total, "total");
        return safePart.multiply(ONE_HUNDRED)
                .divide(safeTotal, 2, ROUNDING_MODE);
    }
}
