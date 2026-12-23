package com.aryan.expensetracker.expense.dto;

import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Public API representation of a recorded expense entry.
 */
public record ExpenseResponse(
        Long id,
        Long userId,
        Long categoryId,
        String categoryName,
        BigDecimal amount,
        String currency,
        String description,
        String merchant,
        LocalDate expenseDate,
        PaymentMethod paymentMethod,
        Long version,
        Instant createdAt,
        Instant updatedAt,
        String createdBy,
        String updatedBy) {

    public static ExpenseResponse from(Expense expense) {
        return new ExpenseResponse(
                expense.getId(),
                expense.getUser().getId(),
                expense.getCategory().getId(),
                expense.getCategory().getName(),
                expense.getAmount(),
                expense.getCurrency(),
                expense.getDescription(),
                expense.getMerchant(),
                expense.getExpenseDate(),
                expense.getPaymentMethod(),
                expense.getVersion(),
                expense.getCreatedAt(),
                expense.getUpdatedAt(),
                expense.getCreatedBy(),
                expense.getUpdatedBy());
    }
}
