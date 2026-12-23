package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Category;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence gateway for system-seeded and user-owned {@link Category} entities.
 */
public interface CategoryRepository extends JpaRepository<Category, Long> {

    @Query("""
            SELECT c FROM Category c
            LEFT JOIN FETCH c.user
            WHERE c.deleted = false
              AND (c.systemDefault = true OR c.user.id = :userId)
            ORDER BY c.systemDefault DESC, c.name ASC
            """)
    List<Category> findAllVisibleToUser(@Param("userId") Long userId);

    @EntityGraph(attributePaths = "user")
    Optional<Category> findWithUserById(Long id);

    Optional<Category> findByUserIdAndNameIgnoreCase(Long userId, String name);

    boolean existsBySystemDefaultTrueAndDeletedFalseAndNameIgnoreCase(String name);
}
