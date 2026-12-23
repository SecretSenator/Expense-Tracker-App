package com.aryan.expensetracker.expense.dto;

import com.aryan.expensetracker.domain.entity.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request payload for updating an existing expense, with optional optimistic {@code version}.
 */
public record UpdateExpenseRequest(
        @NotNull(message = "categoryId must not be null")
        Long categoryId,

        @NotNull(message = "amount must not be null")
        @DecimalMin(value = "0.0001", message = "amount must be greater than zero")
        @Digits(integer = 15, fraction = 4, message = "amount supports up to 15 integer digits and 4 decimal places")
        BigDecimal amount,

        @Size(min = 3, max = 3, message = "currency must be a 3-letter ISO-4217 code")
        String currency,

        @NotBlank(message = "description must not be blank")
        @Size(max = 255, message = "description must not exceed 255 characters")
        String description,

        @Size(max = 120, message = "merchant must not exceed 120 characters")
        String merchant,

        @NotNull(message = "expenseDate must not be null")
        LocalDate expenseDate,

        PaymentMethod paymentMethod,

        @PositiveOrZero(message = "version must not be negative")
        Long version) {
}
