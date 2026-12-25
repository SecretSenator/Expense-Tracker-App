package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * Executes keyset-paginated expense feed queries via JPA Criteria DTO projection,
 * joining only {@code categories} and omitting {@code users} and {@code COUNT(*)}.
 */
public class ExpenseQueryRepositoryImpl implements ExpenseQueryRepository {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public List<ExpenseResponse> findFeed(Specification<Expense> specification, int limit) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<ExpenseResponse> query = cb.createQuery(ExpenseResponse.class);
        Root<Expense> root = query.from(Expense.class);
        Join<Expense, Category> categoryJoin = root.join("category", JoinType.INNER);

        query.select(cb.construct(
                ExpenseResponse.class,
                root.get("id"),
                root.get("user").get("id"),
                categoryJoin.get("id"),
                categoryJoin.get("name"),
                root.get("amount"),
                root.get("currency"),
                root.get("description"),
                root.get("merchant"),
                root.get("expenseDate"),
                root.get("paymentMethod"),
                root.get("version"),
                root.get("createdAt"),
                root.get("updatedAt"),
                root.get("createdBy"),
                root.get("updatedBy")));

        if (specification != null) {
            Predicate predicate = specification.toPredicate(root, query, cb);
            if (predicate != null) {
                query.where(predicate);
            }
        }

        query.orderBy(cb.desc(root.get("expenseDate")), cb.desc(root.get("id")));
        return entityManager.createQuery(query)
                .setMaxResults(limit)
                .getResultList();
    }
}
