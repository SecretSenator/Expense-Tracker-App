package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.expense.dto.ExpenseCursor;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.data.jpa.domain.Specification;

/**
 * Composable JPA {@link Specification} builders for multi-criteria expense filtering
 * and keyset/cursor seeking with mandatory user isolation and soft-delete exclusion.
 */
public final class ExpenseSpecification {

    private static final char LIKE_ESCAPE_CHAR = '!';

    private ExpenseSpecification() {
    }

    public static Specification<Expense> withFilters(Long userId, ExpenseFilterCriteria filter) {
        Objects.requireNonNull(userId, "userId must not be null");
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("user").get("id"), userId));
            predicates.add(cb.isFalse(root.get("deleted")));

            if (filter != null) {
                if (filter.startDate() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(root.get("expenseDate"), filter.startDate()));
                }
                if (filter.endDate() != null) {
                    predicates.add(cb.lessThanOrEqualTo(root.get("expenseDate"), filter.endDate()));
                }
                if (filter.categoryId() != null) {
                    predicates.add(cb.equal(root.get("category").get("id"), filter.categoryId()));
                }
                if (filter.minAmount() != null) {
                    predicates.add(cb.greaterThanOrEqualTo(root.get("amount"), filter.minAmount()));
                }
                if (filter.maxAmount() != null) {
                    predicates.add(cb.lessThanOrEqualTo(root.get("amount"), filter.maxAmount()));
                }
                if (filter.paymentMethod() != null) {
                    predicates.add(cb.equal(root.get("paymentMethod"), filter.paymentMethod()));
                }
                if (filter.currency() != null && !filter.currency().isBlank()) {
                    predicates.add(cb.equal(
                            root.get("currency"),
                            filter.currency().trim().toUpperCase(Locale.ROOT)));
                }
                if (filter.search() != null && !filter.search().isBlank()) {
                    String pattern = "%" + escapeLikePattern(filter.search().trim().toLowerCase(Locale.ROOT)) + "%";
                    predicates.add(cb.or(
                            cb.like(cb.lower(root.get("description")), pattern, LIKE_ESCAPE_CHAR),
                            cb.like(cb.lower(root.get("merchant")), pattern, LIKE_ESCAPE_CHAR)));
                }
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Seeks strictly past {@code (expenseDate, id)} in descending order so MySQL 8.4's range
     * optimizer decomposes the disjunction into two disjoint B-Tree index intervals.
     */
    public static Specification<Expense> afterCursor(ExpenseCursor cursor) {
        if (cursor == null) {
            return (root, query, cb) -> cb.conjunction();
        }
        return (root, query, cb) -> {
            Predicate strictlyEarlierDate = cb.lessThan(root.get("expenseDate"), cursor.expenseDate());
            Predicate sameDateSmallerId = cb.and(
                    cb.equal(root.get("expenseDate"), cursor.expenseDate()),
                    cb.lessThan(root.get("id"), cursor.id()));
            return cb.or(strictlyEarlierDate, sameDateSmallerId);
        };
    }

    private static String escapeLikePattern(String input) {
        return input
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }
}
