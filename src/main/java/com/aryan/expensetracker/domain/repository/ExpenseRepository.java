package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.expense.dto.CategorySpendingProjection;
import com.aryan.expensetracker.expense.dto.CurrencySpendingProjection;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for {@link Expense} records, dynamic specifications, keyset feeds,
 * and aggregate reporting projections.
 */
public interface ExpenseRepository
        extends JpaRepository<Expense, Long>, JpaSpecificationExecutor<Expense>, ExpenseQueryRepository {

    @EntityGraph(attributePaths = {"category", "user"})
    Optional<Expense> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"category", "user"})
    Page<Expense> findByUserIdAndDeletedFalse(Long userId, Pageable pageable);

    @Override
    @EntityGraph(attributePaths = {"category", "user"})
    Page<Expense> findAll(Specification<Expense> spec, Pageable pageable);

    boolean existsByCategoryIdAndDeletedFalse(Long categoryId);

    @Query("""
            SELECT COALESCE(SUM(e.amount), 0) FROM Expense e
            WHERE e.user.id = :userId
              AND e.deleted = false
              AND e.expenseDate >= :startDate
              AND e.expenseDate <= :endDate
              AND (:categoryId IS NULL OR e.category.id = :categoryId)
            """)
    BigDecimal sumActiveAmountForScope(
            @Param("userId") Long userId,
            @Param("categoryId") Long categoryId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("""
            SELECT DISTINCT e.currency FROM Expense e
            WHERE e.user.id = :userId
              AND e.deleted = false
              AND e.expenseDate >= :startDate
              AND e.expenseDate <= :endDate
              AND (:categoryId IS NULL OR e.category.id = :categoryId)
            """)
    List<String> findDistinctCurrenciesForScope(
            @Param("userId") Long userId,
            @Param("categoryId") Long categoryId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate);

    @Query("""
            SELECT new com.aryan.expensetracker.expense.dto.CurrencySpendingProjection(
                e.currency,
                COUNT(e.id),
                SUM(e.amount),
                MIN(e.amount),
                MAX(e.amount)
            )
            FROM Expense e
            WHERE e.user.id = :userId
              AND e.deleted = false
              AND e.expenseDate >= :startDate
              AND e.expenseDate <= :endDate
              AND (:currency IS NULL OR e.currency = :currency)
            GROUP BY e.currency
            ORDER BY SUM(e.amount) DESC, e.currency ASC
            """)
    List<CurrencySpendingProjection> summarizeByCurrency(
            @Param("userId") Long userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            @Param("currency") String currency);

    @Query("""
            SELECT new com.aryan.expensetracker.expense.dto.CategorySpendingProjection(
                c.id,
                c.name,
                e.currency,
                COUNT(e.id),
                SUM(e.amount)
            )
            FROM Expense e
            JOIN e.category c
            WHERE e.user.id = :userId
              AND e.deleted = false
              AND e.expenseDate >= :startDate
              AND e.expenseDate <= :endDate
              AND (:currency IS NULL OR e.currency = :currency)
            GROUP BY c.id, c.name, e.currency
            ORDER BY SUM(e.amount) DESC, c.name ASC
            """)
    List<CategorySpendingProjection> summarizeByCategory(
            @Param("userId") Long userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            @Param("currency") String currency);
}
