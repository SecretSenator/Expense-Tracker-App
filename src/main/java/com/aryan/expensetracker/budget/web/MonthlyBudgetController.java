package com.aryan.expensetracker.budget.web;

import com.aryan.expensetracker.budget.dto.CreateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.dto.MonthlyBudgetResponse;
import com.aryan.expensetracker.budget.dto.UpdateMonthlyBudgetRequest;
import com.aryan.expensetracker.budget.service.MonthlyBudgetService;
import com.aryan.expensetracker.security.UserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for managing monthly overall and per-category spending limits.
 */
@RestController
@RequestMapping("/api/v1/budgets")
@Tag(name = "Monthly Budgets", description = "Monthly budget limits and optimistic concurrency control")
public class MonthlyBudgetController {

    private final MonthlyBudgetService monthlyBudgetService;

    public MonthlyBudgetController(MonthlyBudgetService monthlyBudgetService) {
        this.monthlyBudgetService = monthlyBudgetService;
    }

    @PostMapping
    @Operation(summary = "Create monthly budget", description = "Creates an overall or category-specific monthly budget and reconciles existing expenses")
    public ResponseEntity<MonthlyBudgetResponse> createBudget(
            @Valid @RequestBody CreateMonthlyBudgetRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        MonthlyBudgetResponse created = monthlyBudgetService.createBudget(request, principal);
        return ResponseEntity.created(URI.create("/api/v1/budgets/" + created.id())).body(created);
    }

    @GetMapping
    @Operation(summary = "List monthly budgets", description = "Lists caller's monthly budgets filtered optionally by year and month")
    public ResponseEntity<List<MonthlyBudgetResponse>> listBudgets(
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer month,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(monthlyBudgetService.listBudgets(year, month, principal));
    }

    @GetMapping("/{budgetId}")
    @Operation(summary = "Get monthly budget", description = "Returns a single monthly budget owned by the caller")
    public ResponseEntity<MonthlyBudgetResponse> getBudget(
            @PathVariable Long budgetId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(monthlyBudgetService.getBudget(budgetId, principal));
    }

    @PutMapping("/{budgetId}")
    @Operation(summary = "Update budget limit", description = "Updates budget limit safely using @Version optimistic locking")
    public ResponseEntity<MonthlyBudgetResponse> updateBudgetLimit(
            @PathVariable Long budgetId,
            @Valid @RequestBody UpdateMonthlyBudgetRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(monthlyBudgetService.updateBudgetLimit(budgetId, request, principal));
    }

    @DeleteMapping("/{budgetId}")
    @Operation(summary = "Delete monthly budget", description = "Deletes a monthly budget owned by the caller")
    public ResponseEntity<Void> deleteBudget(
            @PathVariable Long budgetId,
            @AuthenticationPrincipal UserPrincipal principal) {
        monthlyBudgetService.deleteBudget(budgetId, principal);
        return ResponseEntity.noContent().build();
    }
}
