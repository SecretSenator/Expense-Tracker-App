package com.aryan.expensetracker.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.aryan.expensetracker.common.web.CursorPageResponse;
import com.aryan.expensetracker.domain.entity.Category;
import com.aryan.expensetracker.domain.entity.Expense;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.CategoryRepository;
import com.aryan.expensetracker.domain.repository.ExpenseRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import com.aryan.expensetracker.expense.service.ExpenseAnalyticsService;
import com.aryan.expensetracker.expense.service.ExpenseService;
import com.aryan.expensetracker.security.UserPrincipal;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Verifies Day 4 MySQL 8.4 + Flyway V2 execution, zero N+1 SQL statements via Hibernate
 * {@link Statistics}, keyset cursor traversal, dynamic filter accuracy, and single-query aggregations.
 */
@SpringBootTest(properties = {
    "spring.jpa.properties.hibernate.generate_statistics=true",
    "spring.jpa.show-sql=false",
    "logging.level.org.hibernate.SQL=WARN"
})
class Day4MySqlQueryTuningIT {

    private static final String TEST_USER_EMAIL = "day4-it-primary@example.com";
    private static final String OTHER_USER_EMAIL = "day4-it-other@example.com";

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private ExpenseAnalyticsService expenseAnalyticsService;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UserPrincipal primaryPrincipal;
    private List<Category> categories;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        cleanUpTestUsers();
        User primary = userRepository.saveAndFlush(
                new User(TEST_USER_EMAIL, "bcrypt-placeholder", "Day4 IT Primary", Role.ROLE_USER));
        User other = userRepository.saveAndFlush(
                new User(OTHER_USER_EMAIL, "bcrypt-placeholder", "Day4 IT Other", Role.ROLE_USER));
        primaryPrincipal = UserPrincipal.fromUser(primary);

        categories = categoryRepository.findAllVisibleToUser(primary.getId());
        assertThat(categories).hasSizeGreaterThanOrEqualTo(5);

        // Seed 25 active rows spanning multiple categories + same-date ties, 2 soft-deleted, and 3 for other user
        List<Expense> seed = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            Category category = categories.get(i % categories.size());
            LocalDate date = LocalDate.of(2026, 12, 20).minusDays(i / 3);
            BigDecimal amount = new BigDecimal(100 + i * 10);
            String currency = (i % 5 == 0) ? "USD" : "INR";
            String desc = (i == 0) ? "50% Promo_Coffee" : "Expense item #" + i;
            String merchant = (i == 0) ? "Cafe_100%" : "Merchant #" + (i % 4);
            seed.add(new Expense(
                    primary, category, amount, currency, desc, merchant, date,
                    i % 2 == 0 ? PaymentMethod.UPI : PaymentMethod.CARD));
        }

        Expense deletedExpense = new Expense(
                primary, categories.get(0), new BigDecimal("999.00"), "INR",
                "Deleted entry", "GhostShop", LocalDate.of(2026, 12, 20), PaymentMethod.CASH);
        deletedExpense.markDeleted(Instant.now());
        seed.add(deletedExpense);

        for (int i = 0; i < 3; i++) {
            seed.add(new Expense(
                    other, categories.get(0), new BigDecimal("500.00"), "INR",
                    "Other user entry", "OtherShop", LocalDate.of(2026, 12, 20), PaymentMethod.CARD));
        }
        expenseRepository.saveAllAndFlush(seed);

        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    @AfterEach
    void tearDown() {
        cleanUpTestUsers();
    }

    @Test
    void offsetAndCursorQueriesProduceZeroNPlusOneQueriesAndConsistentResults() {
        // 1. Offset pagination across multiple categories: strictly 2 SQL statements (content + count)
        statistics.clear();
        Page<ExpenseResponse> page = expenseService.listExpenses(
                ExpenseFilterCriteria.empty(),
                PageRequest.of(0, 10, Sort.by(Sort.Order.desc("expenseDate"), Sort.Order.desc("id"))),
                primaryPrincipal);

        assertThat(page.getTotalElements()).isEqualTo(25L);
        assertThat(page.getContent()).hasSize(10);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2L);

        // 2. Cursor feed across all 25 active items: strictly 1 SQL statement per page (no COUNT(*), no N+1)
        List<Long> traversedIds = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            statistics.clear();
            CursorPageResponse<ExpenseResponse> feed = expenseService.listExpensesFeed(
                    ExpenseFilterCriteria.empty(), cursor, 7, primaryPrincipal);
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
            feed.items().forEach(item -> traversedIds.add(item.id()));
            cursor = feed.nextCursor();
            pages++;
            if (!feed.hasNext()) {
                assertThat(cursor).isNull();
            }
        } while (cursor != null);

        assertThat(pages).isEqualTo(4); // 7 + 7 + 7 + 4 = 25
        assertThat(traversedIds).hasSize(25).doesNotHaveDuplicates();

        // 3. LIKE wildcard escaping for '%' and '_' in search filter
        CursorPageResponse<ExpenseResponse> escapedSearch = expenseService.listExpensesFeed(
                new ExpenseFilterCriteria(null, null, null, null, null, "50% promo_coffee", null, null),
                null, 10, primaryPrincipal);
        assertThat(escapedSearch.items()).hasSize(1);
        assertThat(escapedSearch.items().get(0).description()).isEqualTo("50% Promo_Coffee");

        // 4. Monthly summary & category breakdown execute 1 SQL statement each
        statistics.clear();
        MonthlyExpenseSummaryResponse summary = expenseAnalyticsService.getMonthlySummary(
                2026, 12, null, primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(summary.totalCount()).isEqualTo(25L);
        assertThat(summary.byCurrency()).hasSize(2);

        statistics.clear();
        CategoryBreakdownResponse breakdown = expenseAnalyticsService.getCategoryBreakdown(
                2026, 12, null, null, "INR", primaryPrincipal);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1L);
        assertThat(breakdown.totalCount()).isEqualTo(20L);
        assertThat(breakdown.categories()).isNotEmpty();
    }

    private void cleanUpTestUsers() {
        jdbcTemplate.update(
                "DELETE e FROM expenses e JOIN users u ON u.id = e.user_id WHERE u.email IN (?, ?)",
                TEST_USER_EMAIL, OTHER_USER_EMAIL);
        jdbcTemplate.update(
                "DELETE FROM users WHERE email IN (?, ?)",
                TEST_USER_EMAIL, OTHER_USER_EMAIL);
    }
}
