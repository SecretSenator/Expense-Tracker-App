package com.aryan.expensetracker.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.expense.dto.ExpenseCursor;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

class ExpenseSpecificationTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void buildsTenantIsolatedPredicatesAndEscapesLikeWildcards() {
        Root<Expense> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);

        Path userPath = mock(Path.class);
        Path userIdPath = mock(Path.class);
        Path deletedPath = mock(Path.class);
        Path expenseDatePath = mock(Path.class);
        Path categoryPath = mock(Path.class);
        Path categoryIdPath = mock(Path.class);
        Path amountPath = mock(Path.class);
        Path paymentMethodPath = mock(Path.class);
        Path currencyPath = mock(Path.class);
        Path descriptionPath = mock(Path.class);
        Path merchantPath = mock(Path.class);
        Expression lowerDesc = mock(Expression.class);
        Expression lowerMerchant = mock(Expression.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get("user")).thenReturn(userPath);
        when(userPath.get("id")).thenReturn(userIdPath);
        when(root.get("deleted")).thenReturn(deletedPath);
        when(root.get("expenseDate")).thenReturn(expenseDatePath);
        when(root.get("category")).thenReturn(categoryPath);
        when(categoryPath.get("id")).thenReturn(categoryIdPath);
        when(root.get("amount")).thenReturn(amountPath);
        when(root.get("paymentMethod")).thenReturn(paymentMethodPath);
        when(root.get("currency")).thenReturn(currencyPath);
        when(root.get("description")).thenReturn(descriptionPath);
        when(root.get("merchant")).thenReturn(merchantPath);

        when(cb.lower(descriptionPath)).thenReturn(lowerDesc);
        when(cb.lower(merchantPath)).thenReturn(lowerMerchant);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.isFalse(deletedPath)).thenReturn(predicate);
        when(cb.greaterThanOrEqualTo(any(), any(Comparable.class))).thenReturn(predicate);
        when(cb.lessThanOrEqualTo(any(), any(Comparable.class))).thenReturn(predicate);
        when(cb.like(any(Expression.class), any(String.class), eq('!'))).thenReturn(predicate);
        when(cb.or(any(Predicate.class), any(Predicate.class))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        ExpenseFilterCriteria filter = new ExpenseFilterCriteria(
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                10L,
                new BigDecimal("50.00"),
                new BigDecimal("500.00"),
                "50%_deal!",
                PaymentMethod.UPI,
                "inr");

        Specification<Expense> spec = ExpenseSpecification.withFilters(7L, filter);
        Predicate result = spec.toPredicate(root, query, cb);

        assertThat(result).isSameAs(predicate);
        verify(cb).equal(userIdPath, 7L);
        verify(cb).isFalse(deletedPath);
        verify(cb).equal(categoryIdPath, 10L);
        verify(cb).equal(paymentMethodPath, PaymentMethod.UPI);
        verify(cb).equal(currencyPath, "INR");
        verify(cb).like(lowerDesc, "%50!%!_deal!!%", '!');
        verify(cb).like(lowerMerchant, "%50!%!_deal!!%", '!');
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void buildsDescendingKeysetCursorPredicateAndConjunctionWhenNull() {
        Root<Expense> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Predicate conjunction = mock(Predicate.class);
        when(cb.conjunction()).thenReturn(conjunction);

        assertThat(ExpenseSpecification.afterCursor(null).toPredicate(root, query, cb)).isSameAs(conjunction);
        verifyNoMoreInteractions(root);

        Path datePath = mock(Path.class);
        Path idPath = mock(Path.class);
        Predicate predicate = mock(Predicate.class);
        when(root.get("expenseDate")).thenReturn(datePath);
        when(root.get("id")).thenReturn(idPath);
        when(cb.lessThan(datePath, LocalDate.of(2026, 12, 20))).thenReturn(predicate);
        when(cb.equal(datePath, LocalDate.of(2026, 12, 20))).thenReturn(predicate);
        when(cb.lessThan(idPath, 42L)).thenReturn(predicate);
        when(cb.and(any(Predicate.class), any(Predicate.class))).thenReturn(predicate);
        when(cb.or(any(Predicate.class), any(Predicate.class))).thenReturn(predicate);

        Predicate cursorPredicate = ExpenseSpecification
                .afterCursor(new ExpenseCursor(LocalDate.of(2026, 12, 20), 42L))
                .toPredicate(root, query, cb);

        assertThat(cursorPredicate).isSameAs(predicate);
        verify(cb).lessThan(datePath, LocalDate.of(2026, 12, 20));
        verify(cb).lessThan(idPath, 42L);
    }
}
