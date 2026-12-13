package com.aryan.expensetracker.common.exception;

/**
 * Machine-readable domain error codes returned in RFC 7807 {@code ProblemDetail} responses.
 */
public enum ErrorCode {
    VALIDATION_FAILED("validation-failed", "Validation Failed"),
    MALFORMED_REQUEST("malformed-request", "Malformed Request Body"),
    RESOURCE_NOT_FOUND("resource-not-found", "Resource Not Found"),
    BUSINESS_RULE_VIOLATION("business-rule-violation", "Business Rule Violation"),
    OPTIMISTIC_LOCK_CONFLICT("optimistic-lock-conflict", "Concurrent Modification Conflict"),
    DATA_CONFLICT("data-conflict", "Data Integrity Conflict"),
    IDEMPOTENCY_CONFLICT("idempotency-conflict", "Idempotency Key Conflict"),
    UNAUTHORIZED("unauthorized", "Authentication Required"),
    ACCESS_DENIED("access-denied", "Access Denied"),
    RATE_LIMIT_EXCEEDED("rate-limit-exceeded", "Rate Limit Exceeded"),
    INTERNAL_ERROR("internal-error", "Internal Server Error");

    private final String slug;
    private final String title;

    ErrorCode(String slug, String title) {
        this.slug = slug;
        this.title = title;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }
}
