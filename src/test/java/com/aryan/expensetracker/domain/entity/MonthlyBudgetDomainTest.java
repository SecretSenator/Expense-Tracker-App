package com.aryan.expensetracker.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aryan.expensetracker.domain.entity.MonthlyBudget.ThresholdCrossed;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MonthlyBudgetDomainTest {

    private final User sampleUser = new User("aryan@example.com", "$2a$10$hash", "Aryan Asgar", Role.ROLE_USER);

    @Test
    void recordSpendingTransitionsThresholdsMonotonicallyAndReversesCleanly() {
        MonthlyBudget budget = new MonthlyBudget(
                sampleUser,
                null,
                2026,
                12,
                new BigDecimal("1000.00"),
                "INR");

        assertThat(budget.recordSpending(new BigDecimal("500.00")))
                .isEqualTo(ThresholdCrossed.NONE);
        assertThat(budget.isAlert80Sent()).isFalse();

        assertThat(budget.recordSpending(new BigDecimal("300.00")))
                .isEqualTo(ThresholdCrossed.WARNING_80);
        assertThat(budget.isAlert80Sent()).isTrue();
        assertThat(budget.isAlert100Sent()).isFalse();

        // Staying between 80% and 100% must not re-fire WARNING_80
        assertThat(budget.recordSpending(new BigDecimal("100.00")))
                .isEqualTo(ThresholdCrossed.NONE);

        assertThat(budget.recordSpending(new BigDecimal("150.00")))
                .isEqualTo(ThresholdCrossed.EXCEEDED_100);
        assertThat(budget.isAlert100Sent()).isTrue();
        assertThat(budget.getSpentAmount()).isEqualByComparingTo("1050.0000");

        // Reversing drops utilization back below 80% and resets flags cleanly
        budget.reverseSpending(new BigDecimal("350.00"));
        assertThat(budget.getSpentAmount()).isEqualByComparingTo("700.0000");
        assertThat(budget.isAlert80Sent()).isFalse();
        assertThat(budget.isAlert100Sent()).isFalse();

        // Over-reversal floors safely at 0.0000
        budget.reverseSpending(new BigDecimal("999.00"));
        assertThat(budget.getSpentAmount()).isEqualByComparingTo("0.0000");
    }

    @Test
    void rejectsInvalidMonthOrLimit() {
        assertThatThrownBy(() -> new MonthlyBudget(sampleUser, null, 2026, 13, BigDecimal.TEN, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MonthlyBudget(sampleUser, null, 2026, 12, BigDecimal.ZERO, "INR"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
