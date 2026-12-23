package com.aryan.expensetracker.budget.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Request payload for creating an overall ({@code categoryId == null}) or per-category monthly budget.
 */
public record CreateMonthlyBudgetRequest(
        Long categoryId,

        @NotNull(message = "year must not be null")
        @Min(value = 1970, message = "year must be >= 1970")
        @Max(value = 2100, message = "year must be <= 2100")
        Integer year,

        @NotNull(message = "month must not be null")
        @Min(value = 1, message = "month must be between 1 and 12")
        @Max(value = 12, message = "month must be between 1 and 12")
        Integer month,

        @NotNull(message = "limitAmount must not be null")
        @DecimalMin(value = "0.0001", message = "limitAmount must be greater than zero")
        @Digits(integer = 15, fraction = 4, message = "limitAmount supports up to 15 integer digits and 4 decimal places")
        BigDecimal limitAmount,

        @Size(min = 3, max = 3, message = "currency must be a 3-letter ISO-4217 code")
        String currency) {
}
