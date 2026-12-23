package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Expense;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for {@link Expense} records.
 */
public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    @EntityGraph(attributePaths = {"category", "user"})
    Optional<Expense> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"category", "user"})
    Page<Expense> findByUserIdAndDeletedFalse(Long userId, Pageable pageable);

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
}
