package com.aryan.expensetracker.domain.repository;

import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * Custom criteria-projection query methods for keyset pagination without {@code COUNT(*)} overhead.
 */
public interface ExpenseQueryRepository {

    List<ExpenseResponse> findFeed(Specification<Expense> specification, int limit);
}
