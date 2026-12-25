package com.aryan.expensetracker.expense.dto;

import com.aryan.expensetracker.domain.entity.PaymentMethod;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * Dynamic multi-criteria filter parameters for querying active user expenses.
 */
public record ExpenseFilterCriteria(
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
        Long categoryId,
        BigDecimal minAmount,
        BigDecimal maxAmount,
        String search,
        PaymentMethod paymentMethod,
        String currency) {

    public static ExpenseFilterCriteria empty() {
        return new ExpenseFilterCriteria(null, null, null, null, null, null, null, null);
    }
}
