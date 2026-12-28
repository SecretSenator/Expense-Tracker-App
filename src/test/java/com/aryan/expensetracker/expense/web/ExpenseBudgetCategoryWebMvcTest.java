package com.aryan.expensetracker.expense.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aryan.expensetracker.budget.dto.CreateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.dto.MonthlyBudgetResponse;
import com.aryan.expensetracker.budget.dto.UpdateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.service.MonthlyBudgetService;
import com.aryan.expensetracker.budget.web.MonthlyBudgetController;
import com.aryan.expensetracker.category.dto.CategoryResponse;
import com.aryan.expensetracker.category.dto.CreateCategoryRequest;
import com.aryan.expensetracker.category.dto.UpdateCategoryRequest;
import com.aryan.expensetracker.category.service.CategoryService;
import com.aryan.expensetracker.category.web.CategoryController;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.GlobalExceptionHandler;
import com.aryan.expensetracker.common.web.CorrelationIdFilter;
import com.aryan.expensetracker.common.web.CursorPageResponse;
import com.aryan.expensetracker.config.SecurityConfig;
import com.aryan.expensetracker.domain.entity.PaymentMethod;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownItemResponse;
import com.aryan.expensetracker.expense.dto.CategoryBreakdownResponse;
import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.CurrencySummaryResponse;
import com.aryan.expensetracker.expense.dto.ExpenseFilterCriteria;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.MonthlyExpenseSummaryResponse;
import com.aryan.expensetracker.expense.dto.UpdateExpenseRequest;
import com.aryan.expensetracker.expense.service.ExpenseAnalyticsService;
import com.aryan.expensetracker.expense.service.ExpenseService;
import com.aryan.expensetracker.idempotency.IdempotencyService.IdempotentResult;
import com.aryan.expensetracker.ratelimit.RateLimitDecision;
import com.aryan.expensetracker.ratelimit.RateLimitFilter;
import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import com.aryan.expensetracker.ratelimit.RateLimiter;
import com.aryan.expensetracker.security.JwtAccessDeniedHandler;
import com.aryan.expensetracker.security.JwtAuthenticationEntryPoint;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.TokenStore;
import com.aryan.expensetracker.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = {CategoryController.class, MonthlyBudgetController.class, ExpenseController.class})
@Import({
    SecurityConfig.class,
    JwtService.class,
    JwtAuthenticationEntryPoint.class,
    JwtAccessDeniedHandler.class,
    ResourceAccessGuard.class,
    CorrelationIdFilter.class,
    GlobalExceptionHandler.class,
    ExpenseBudgetCategoryWebMvcTest.StubTokenStoreConfig.class
})
class ExpenseBudgetCategoryWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StubRateLimiter rateLimiter;

    @MockitoBean
    private CategoryService categoryService;

    @MockitoBean
    private MonthlyBudgetService monthlyBudgetService;

    @MockitoBean
    private ExpenseService expenseService;

    @MockitoBean
    private ExpenseAnalyticsService expenseAnalyticsService;

    private String userToken;

    @BeforeEach
    void setUp() {
        rateLimiter.reset();
        User user = new User("user1@example.com", "hash", "User One", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 1L);
        userToken = jwtService.generateAccessToken(UserPrincipal.fromUser(user), "sid-1").token();
    }

    @Test
    void rejectsUnauthenticatedCallsWith401() throws Exception {
        mockMvc.perform(get("/api/v1/categories"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/budgets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/expenses"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/expenses/feed"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/expenses/summary"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void categoryAndBudgetEndpointsWorkAndValidateInputAndConflicts() throws Exception {
        Instant now = Instant.parse("2026-12-22T10:00:00Z");
        CategoryResponse createdCategory = new CategoryResponse(
                20L, "Coffee", "Daily espresso", false, 1L, 0L, now, now);
        when(categoryService.createCategory(any(CreateCategoryRequest.class), any()))
                .thenReturn(createdCategory);
        when(categoryService.listCategories(any())).thenReturn(List.of(createdCategory));

        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new CreateCategoryRequest("Coffee", "Daily espresso"))))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/categories/20"))
                .andExpect(jsonPath("$.name").value("Coffee"));

        mockMvc.perform(get("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(20));

        when(categoryService.getCategory(eq(20L), any())).thenReturn(createdCategory);
        mockMvc.perform(get("/api/v1/categories/20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(20));

        CategoryResponse updatedCategory = new CategoryResponse(
                20L, "Coffee & Tea", "Cafes", false, 1L, 1L, now, now);
        when(categoryService.updateCategory(eq(20L), any(UpdateCategoryRequest.class), any()))
                .thenReturn(updatedCategory);
        mockMvc.perform(put("/api/v1/categories/20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpdateCategoryRequest("Coffee & Tea", "Cafes", 0L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Coffee & Tea"));

        doNothing().when(categoryService).deleteCategory(eq(20L), any());
        mockMvc.perform(delete("/api/v1/categories/20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());

        MonthlyBudgetResponse budgetResponse = new MonthlyBudgetResponse(
                100L, 1L, 20L, "Coffee", 2026, 12,
                new BigDecimal("1000.0000"), new BigDecimal("0.0000"),
                new BigDecimal("1000.0000"), new BigDecimal("0.00"),
                "INR", false, false, 0L, now, now);
        when(monthlyBudgetService.createBudget(any(CreateMonthlyBudgetRequest.class), any()))
                .thenReturn(budgetResponse);
        when(monthlyBudgetService.listBudgets(eq(2026), eq(12), any())).thenReturn(List.of(budgetResponse));
        when(monthlyBudgetService.getBudget(eq(100L), any())).thenReturn(budgetResponse);

        mockMvc.perform(post("/api/v1/budgets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateMonthlyBudgetRequest(20L, 2026, 12, new BigDecimal("1000.00"), "INR"))))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/budgets/100"))
                .andExpect(jsonPath("$.limitAmount").value(1000.0));

        mockMvc.perform(get("/api/v1/budgets?year=2026&month=12")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(100));

        mockMvc.perform(get("/api/v1/budgets/100")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(100));

        doNothing().when(monthlyBudgetService).deleteBudget(eq(100L), any());
        mockMvc.perform(delete("/api/v1/budgets/100")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());

        // Bean validation failure on invalid month
        mockMvc.perform(post("/api/v1/budgets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateMonthlyBudgetRequest(20L, 2026, 13, new BigDecimal("1000.00"), "INR"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.month").exists());

        // Exhausted optimistic lock failure surfaces 409 OPTIMISTIC_LOCK_CONFLICT
        when(monthlyBudgetService.updateBudgetLimit(eq(100L), any(UpdateMonthlyBudgetRequest.class), any()))
                .thenThrow(new OptimisticLockingFailureException("version conflict"));
        mockMvc.perform(put("/api/v1/budgets/100")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new UpdateMonthlyBudgetRequest(new BigDecimal("1200.00"), 0L))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPTIMISTIC_LOCK_CONFLICT"));
    }

    @Test
    void expenseEndpointsHandleIdempotencyHeadersValidationAndForbidden() throws Exception {
        Instant now = Instant.parse("2026-12-22T10:00:00Z");
        ExpenseResponse expense = new ExpenseResponse(
                500L, 1L, 10L, "Food & Dining", new BigDecimal("250.0000"),
                "INR", "Lunch", "Cafe", LocalDate.of(2026, 12, 22),
                PaymentMethod.UPI, 0L, now, now, "user1@example.com", "user1@example.com");

        when(expenseService.createExpense(any(CreateExpenseRequest.class), eq("idem-abc"), any()))
                .thenReturn(new IdempotentResult<>(201, expense, false))
                .thenReturn(new IdempotentResult<>(201, expense, true));

        CreateExpenseRequest validReq = new CreateExpenseRequest(
                10L, new BigDecimal("250.00"), "INR", "Lunch", "Cafe",
                LocalDate.of(2026, 12, 22), PaymentMethod.UPI);

        // First call returns 201 and X-Idempotency-Replayed: false
        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .header("Idempotency-Key", "idem-abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/expenses/500"))
                .andExpect(header().string("X-Idempotency-Replayed", "false"))
                .andExpect(jsonPath("$.id").value(500));

        // Retry returns 201 and X-Idempotency-Replayed: true
        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .header("Idempotency-Key", "idem-abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Idempotency-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(500));

        // Conflicting payload with same key returns 409 IDEMPOTENCY_CONFLICT
        when(expenseService.createExpense(any(CreateExpenseRequest.class), eq("idem-conflict"), any()))
                .thenThrow(new ConflictException(ErrorCode.IDEMPOTENCY_CONFLICT, "Conflicting payload"));
        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .header("Idempotency-Key", "idem-conflict")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Invalid expense amount and malformed path ID return 400
        CreateExpenseRequest invalidReq = new CreateExpenseRequest(
                10L, new BigDecimal("-10.00"), "INR", "", null, LocalDate.of(2026, 12, 22), PaymentMethod.CASH);
        mockMvc.perform(post("/api/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.amount").exists())
                .andExpect(jsonPath("$.errors.description").exists());

        mockMvc.perform(get("/api/v1/expenses/not-a-number")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // List, cross-user 403, and delete 204
        when(expenseService.listExpenses(any(ExpenseFilterCriteria.class), any(Pageable.class), any()))
                .thenReturn(new PageImpl<>(List.of(expense)));
        mockMvc.perform(get("/api/v1/expenses")
                        .param("startDate", "2026-12-01")
                        .param("endDate", "2026-12-31")
                        .param("categoryId", "10")
                        .param("minAmount", "100")
                        .param("maxAmount", "500")
                        .param("search", "lunch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(500));

        // Malformed query filter date triggers 400 VALIDATION_FAILED
        mockMvc.perform(get("/api/v1/expenses")
                        .param("startDate", "not-a-date")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Cursor feed endpoint
        when(expenseService.listExpensesFeed(any(ExpenseFilterCriteria.class), eq("cursor-1"), eq(10), any()))
                .thenReturn(new CursorPageResponse<>(List.of(expense), "cursor-2", true, 1));
        mockMvc.perform(get("/api/v1/expenses/feed")
                        .param("cursor", "cursor-1")
                        .param("size", "10")
                        .param("categoryId", "10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(500))
                .andExpect(jsonPath("$.nextCursor").value("cursor-2"))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.size").value(1));

        // Summary & category breakdown endpoints
        when(expenseAnalyticsService.getMonthlySummary(eq(2026), eq(12), eq("INR"), any()))
                .thenReturn(new MonthlyExpenseSummaryResponse(
                        2026, 12, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1L,
                        List.of(new CurrencySummaryResponse(
                                "INR", 1L, new BigDecimal("250.0000"),
                                new BigDecimal("250.0000"), new BigDecimal("250.0000"), new BigDecimal("250.0000")))));
        mockMvc.perform(get("/api/v1/expenses/summary")
                        .param("year", "2026")
                        .param("month", "12")
                        .param("currency", "INR")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1))
                .andExpect(jsonPath("$.byCurrency[0].currency").value("INR"));

        when(expenseAnalyticsService.getCategoryBreakdown(
                eq(2026), eq(12), eq(null), eq(null), eq(null), any()))
                .thenReturn(new CategoryBreakdownResponse(
                        LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), 1L,
                        List.of(new CategoryBreakdownItemResponse(
                                10L, "Food & Dining", "INR", 1L,
                                new BigDecimal("250.0000"), new BigDecimal("100.00")))));
        mockMvc.perform(get("/api/v1/expenses/summary/categories")
                        .param("year", "2026")
                        .param("month", "12")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[0].categoryName").value("Food & Dining"))
                .andExpect(jsonPath("$.categories[0].sharePercentage").value(100.0));

        when(expenseService.getExpense(eq(500L), any())).thenReturn(expense);
        mockMvc.perform(get("/api/v1/expenses/500")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(500));

        when(expenseService.updateExpense(eq(500L), any(UpdateExpenseRequest.class), any())).thenReturn(expense);
        mockMvc.perform(put("/api/v1/expenses/500")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new UpdateExpenseRequest(
                                10L, new BigDecimal("250.00"), "INR", "Lunch", "Cafe",
                                LocalDate.of(2026, 12, 22), PaymentMethod.UPI, 0L))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(500));

        when(expenseService.getExpense(eq(999L), any()))
                .thenThrow(new ForbiddenException("You do not have permission to access this expense."));
        mockMvc.perform(get("/api/v1/expenses/999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        doNothing().when(expenseService).deleteExpense(eq(500L), any());
        mockMvc.perform(delete("/api/v1/expenses/500")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isNoContent());
    }

    @Test
    void enforcesAuthenticatedUserExpenseRateLimitWithHeadersAnd429() throws Exception {
        rateLimiter.setBlockingSubject("user:1", 2L, 30L);

        mockMvc.perform(get("/api/v1/expenses/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(header().string(RateLimitFilter.HEADER_LIMIT, "2"))
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "1"));

        mockMvc.perform(get("/api/v1/expenses/summary")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"))
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "0"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"));
    }

    @TestConfiguration
    static class StubTokenStoreConfig {

        @Bean
        StubRateLimiter rateLimiter() {
            return new StubRateLimiter();
        }

        @Bean
        TokenStore tokenStore() {
            return new TokenStore() {
                @Override
                public void storeRefreshSession(String sessionId, Long userId, String refreshJti, Duration ttl) {
                }

                @Override
                public RefreshRotationResult rotateRefreshSession(
                        String sessionId, Long userId, String expectedCurrentJti, String newJti, Duration ttl) {
                    return RefreshRotationResult.ROTATED;
                }

                @Override
                public void revokeSession(String sessionId) {
                }

                @Override
                public void blacklistJti(String jti, Duration ttl) {
                }

                @Override
                public boolean isJtiBlacklisted(String jti) {
                    return false;
                }
            };
        }
    }

    static class StubRateLimiter implements RateLimiter {

        private String blockedSubject;
        private long limit;
        private long retryAfter;
        private boolean firstAllowed = true;

        void reset() {
            blockedSubject = null;
            firstAllowed = true;
        }

        void setBlockingSubject(String subject, long limit, long retryAfter) {
            this.blockedSubject = subject;
            this.limit = limit;
            this.retryAfter = retryAfter;
            this.firstAllowed = true;
        }

        @Override
        public RateLimitDecision tryConsume(String policyName, String subject, PolicyConfig policy) {
            if (blockedSubject != null && blockedSubject.equals(subject)) {
                if (firstAllowed) {
                    firstAllowed = false;
                    return new RateLimitDecision(true, true, limit, limit - 1, 0L, 60L);
                }
                return new RateLimitDecision(false, true, limit, 0L, retryAfter, 60L);
            }
            return RateLimitDecision.bypassed(policy.capacity());
        }
    }
}
