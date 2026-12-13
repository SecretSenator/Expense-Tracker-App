package com.aryan.expensetracker.domain.entity;

import com.aryan.expensetracker.common.util.MoneyUtils;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.LastModifiedBy;

/**
 * Financial expense entry using {@link BigDecimal} scale-4 precision, soft deletion,
 * and optimistic locking via {@code @Version}.
 */
@Entity
@Table(name = "expenses")
public class Expense extends BaseAuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(name = "amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = MoneyUtils.DEFAULT_CURRENCY;

    @Column(name = "description", nullable = false, length = 255)
    private String description;

    @Column(name = "merchant", length = 120)
    private String merchant;

    @Column(name = "expense_date", nullable = false)
    private LocalDate expenseDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 32)
    private PaymentMethod paymentMethod;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @CreatedBy
    @Column(name = "created_by", length = 255, updatable = false)
    private String createdBy;

    @LastModifiedBy
    @Column(name = "updated_by", length = 255)
    private String updatedBy;

    protected Expense() {
    }

    public Expense(
            User user,
            Category category,
            BigDecimal amount,
            String currency,
            String description,
            String merchant,
            LocalDate expenseDate,
            PaymentMethod paymentMethod) {
        this.user = Objects.requireNonNull(user, "user must not be null");
        this.category = Objects.requireNonNull(category, "category must not be null");
        this.amount = MoneyUtils.requirePositive(amount, "amount");
        this.currency = MoneyUtils.normalizeCurrency(currency);
        this.description = description.trim();
        this.merchant = merchant != null ? merchant.trim() : null;
        this.expenseDate = Objects.requireNonNull(expenseDate, "expenseDate must not be null");
        this.paymentMethod = paymentMethod != null ? paymentMethod : PaymentMethod.OTHER;
        this.deleted = false;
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

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDescription() {
        return description;
    }

    public String getMerchant() {
        return merchant;
    }

    public LocalDate getExpenseDate() {
        return expenseDate;
    }

    public PaymentMethod getPaymentMethod() {
        return paymentMethod;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public Long getVersion() {
        return version;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void updateDetails(
            Category category,
            BigDecimal amount,
            String currency,
            String description,
            String merchant,
            LocalDate expenseDate,
            PaymentMethod paymentMethod) {
        this.category = Objects.requireNonNull(category, "category must not be null");
        this.amount = MoneyUtils.requirePositive(amount, "amount");
        this.currency = MoneyUtils.normalizeCurrency(currency);
        this.description = description.trim();
        this.merchant = merchant != null ? merchant.trim() : null;
        this.expenseDate = Objects.requireNonNull(expenseDate, "expenseDate must not be null");
        this.paymentMethod = paymentMethod != null ? paymentMethod : PaymentMethod.OTHER;
    }

    public void markDeleted(Instant deletedAt) {
        this.deleted = true;
        this.deletedAt = Objects.requireNonNull(deletedAt, "deletedAt must not be null");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Expense other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
