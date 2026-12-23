package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.MonthlyBudget;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for {@link MonthlyBudget} records protected by {@code @Version}.
 */
public interface MonthlyBudgetRepository extends JpaRepository<MonthlyBudget, Long> {

    @EntityGraph(attributePaths = {"category", "user"})
    Optional<MonthlyBudget> findWithDetailsById(Long id);

    Optional<MonthlyBudget> findByUserIdAndCategoryIsNullAndBudgetYearAndBudgetMonth(
            Long userId,
            Integer budgetYear,
            Integer budgetMonth);

    Optional<MonthlyBudget> findByUserIdAndCategoryIdAndBudgetYearAndBudgetMonth(
            Long userId,
            Long categoryId,
            Integer budgetYear,
            Integer budgetMonth);

    boolean existsByCategoryId(Long categoryId);

    @Query("""
            SELECT b FROM MonthlyBudget b
            LEFT JOIN FETCH b.category
            JOIN FETCH b.user
            WHERE b.user.id = :userId
              AND (:year IS NULL OR b.budgetYear = :year)
              AND (:month IS NULL OR b.budgetMonth = :month)
            ORDER BY b.budgetYear DESC, b.budgetMonth DESC, b.id ASC
            """)
    List<MonthlyBudget> findForUser(
            @Param("userId") Long userId,
            @Param("year") Integer year,
            @Param("month") Integer month);
}
