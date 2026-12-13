package com.aryan.expensetracker.domain.entity;

import com.aryan.expensetracker.common.util.MoneyUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Monthly spending cap per user (overall when {@code category == null}, or per-category).
 * Uses optimistic locking ({@code @Version}) to prevent lost updates under concurrent expenses.
 */
@Entity
@Table(name = "monthly_budgets")
public class MonthlyBudget extends BaseAuditableEntity {

    private static final BigDecimal WARNING_THRESHOLD_PERCENT = new BigDecimal("80.00");
    private static final BigDecimal EXCEEDED_THRESHOLD_PERCENT = new BigDecimal("100.00");

    public enum ThresholdCrossed {
        NONE,
        WARNING_80,
        EXCEEDED_100
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @Column(name = "budget_year", nullable = false)
    private Integer budgetYear;

    @Column(name = "budget_month", nullable = false)
    private Integer budgetMonth;

    @Column(name = "limit_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal limitAmount;

    @Column(name = "spent_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal spentAmount = MoneyUtils.normalize(BigDecimal.ZERO);

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = MoneyUtils.DEFAULT_CURRENCY;

    @Column(name = "alert_80_sent", nullable = false)
    private boolean alert80Sent;

    @Column(name = "alert_100_sent", nullable = false)
    private boolean alert100Sent;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MonthlyBudget() {
    }

    public MonthlyBudget(
            User user,
            Category category,
            int budgetYear,
            int budgetMonth,
            BigDecimal limitAmount,
            String currency) {
        if (budgetMonth < 1 || budgetMonth > 12) {
            throw new IllegalArgumentException("budgetMonth must be between 1 and 12");
        }
        this.user = Objects.requireNonNull(user, "user must not be null");
        this.category = category;
        this.budgetYear = budgetYear;
        this.budgetMonth = budgetMonth;
        this.limitAmount = MoneyUtils.requirePositive(limitAmount, "limitAmount");
        this.spentAmount = MoneyUtils.normalize(BigDecimal.ZERO);
        this.currency = MoneyUtils.normalizeCurrency(currency);
    }

    public Long getId() {
        return id;
    }

    public User getUser() {
        return user;
    }

    public Category getCategory() {
        return category;
    }

    public Integer getBudgetYear() {
        return budgetYear;
    }

    public Integer getBudgetMonth() {
        return budgetMonth;
    }

    public BigDecimal getLimitAmount() {
        return limitAmount;
    }

    public BigDecimal getSpentAmount() {
        return spentAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public boolean isAlert80Sent() {
        return alert80Sent;
    }

    public boolean isAlert100Sent() {
        return alert100Sent;
    }

    public Long getVersion() {
        return version;
    }

    /**
     * Adds an expense amount to {@code spentAmount} and transitions alert flags monotonically.
     */
    public ThresholdCrossed recordSpending(BigDecimal expenseAmount) {
        BigDecimal delta = MoneyUtils.requirePositive(expenseAmount, "expenseAmount");
        this.spentAmount = MoneyUtils.normalize(this.spentAmount.add(delta));
        return evaluateThresholdTransition();
    }

    /**
     * Subtracts a reversed/deleted expense amount safely without dropping below zero.
     */
    public void reverseSpending(BigDecimal reversedAmount) {
        BigDecimal delta = MoneyUtils.requirePositive(reversedAmount, "reversedAmount");
        BigDecimal updated = this.spentAmount.subtract(delta);
        this.spentAmount = updated.signum() < 0
                ? MoneyUtils.normalize(BigDecimal.ZERO)
                : MoneyUtils.normalize(updated);
        syncAlertFlagsAfterReduction();
    }

    public void updateLimit(BigDecimal newLimitAmount) {
        this.limitAmount = MoneyUtils.requirePositive(newLimitAmount, "limitAmount");
        syncAlertFlagsAfterReduction();
    }

    public BigDecimal utilizationPercentage() {
        return MoneyUtils.percentageOf(this.spentAmount, this.limitAmount);
    }

    private ThresholdCrossed evaluateThresholdTransition() {
        BigDecimal utilization = utilizationPercentage();
        if (utilization.compareTo(EXCEEDED_THRESHOLD_PERCENT) >= 0 && !this.alert100Sent) {
            this.alert100Sent = true;
            this.alert80Sent = true;
            return ThresholdCrossed.EXCEEDED_100;
        }
        if (utilization.compareTo(WARNING_THRESHOLD_PERCENT) >= 0 && !this.alert80Sent) {
            this.alert80Sent = true;
            return ThresholdCrossed.WARNING_80;
        }
        return ThresholdCrossed.NONE;
    }

    private void syncAlertFlagsAfterReduction() {
        BigDecimal utilization = utilizationPercentage();
        if (utilization.compareTo(EXCEEDED_THRESHOLD_PERCENT) < 0) {
            this.alert100Sent = false;
        }
        if (utilization.compareTo(WARNING_THRESHOLD_PERCENT) < 0) {
            this.alert80Sent = false;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MonthlyBudget other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
