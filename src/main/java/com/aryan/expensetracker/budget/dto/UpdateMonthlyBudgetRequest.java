package com.aryan.expensetracker.budget.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;

/**
 * Request payload for adjusting a monthly budget limit, with optional optimistic {@code version}.
 */
public record UpdateMonthlyBudgetRequest(
        @NotNull(message = "limitAmount must not be null")
        @DecimalMin(value = "0.0001", message = "limitAmount must be greater than zero")
        @Digits(integer = 15, fraction = 4, message = "limitAmount supports up to 15 integer digits and 4 decimal places")
        BigDecimal limitAmount,

        @PositiveOrZero(message = "version must not be negative")
        Long version) {
}
