package com.aryan.expensetracker.expense.web;

import com.aryan.expensetracker.expense.dto.CreateExpenseRequest;
import com.aryan.expensetracker.expense.dto.ExpenseResponse;
import com.aryan.expensetracker.expense.dto.UpdateExpenseRequest;
import com.aryan.expensetracker.expense.service.ExpenseService;
import com.aryan.expensetracker.idempotency.IdempotencyService.IdempotentResult;
import com.aryan.expensetracker.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for creating, reading, updating, and soft-deleting user expenses with
 * optional {@code Idempotency-Key} replay guarantees.
 */
@RestController
@RequestMapping(ExpenseController.BASE_PATH)
@Tag(name = "Expenses", description = "Expense CRUD with idempotency keys and budget synchronization")
public class ExpenseController {

    public static final String BASE_PATH = "/api/v1/expenses";
    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String IDEMPOTENCY_REPLAYED_HEADER = "X-Idempotency-Replayed";

    private final ExpenseService expenseService;

    public ExpenseController(ExpenseService expenseService) {
        this.expenseService = expenseService;
    }

    @PostMapping
    @Operation(
            summary = "Create expense",
            description = "Records an expense, updates matching monthly budgets, and enforces Idempotency-Key when provided")
    public ResponseEntity<ExpenseResponse> createExpense(
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateExpenseRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        IdempotentResult<ExpenseResponse> result = expenseService.createExpense(request, idempotencyKey, principal);
        ResponseEntity.BodyBuilder responseBuilder = ResponseEntity
                .status(result.statusCode())
                .location(URI.create(BASE_PATH + "/" + result.body().id()));
        if (idempotencyKey != null) {
            responseBuilder.header(IDEMPOTENCY_REPLAYED_HEADER, String.valueOf(result.replayed()));
        }
        return responseBuilder.body(result.body());
    }

    @GetMapping
    @Operation(summary = "List expenses", description = "Lists caller's active expenses with pagination")
    public ResponseEntity<Page<ExpenseResponse>> listExpenses(
            @PageableDefault(size = 20, sort = {"expenseDate", "id"}, direction = Sort.Direction.DESC)
            Pageable pageable,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(expenseService.listExpenses(pageable, principal));
    }

    @GetMapping("/{expenseId}")
    @Operation(summary = "Get expense", description = "Returns an active expense owned by the caller")
    public ResponseEntity<ExpenseResponse> getExpense(
            @PathVariable Long expenseId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(expenseService.getExpense(expenseId, principal));
    }

    @PutMapping("/{expenseId}")
    @Operation(summary = "Update expense", description = "Updates an expense and synchronizes affected monthly budgets")
    public ResponseEntity<ExpenseResponse> updateExpense(
            @PathVariable Long expenseId,
            @Valid @RequestBody UpdateExpenseRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(expenseService.updateExpense(expenseId, request, principal));
    }

    @DeleteMapping("/{expenseId}")
    @Operation(summary = "Delete expense", description = "Soft-deletes an expense and reverses its impact on monthly budgets")
    public ResponseEntity<Void> deleteExpense(
            @PathVariable Long expenseId,
            @AuthenticationPrincipal UserPrincipal principal) {
        expenseService.deleteExpense(expenseId, principal);
        return ResponseEntity.noContent().build();
    }
}
