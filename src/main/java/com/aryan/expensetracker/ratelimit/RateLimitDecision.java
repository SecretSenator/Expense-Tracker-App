package com.aryan.expensetracker.ratelimit;

/**
 * Result of evaluating a rate-limit token bucket check.
 */
public record RateLimitDecision(
        boolean allowed,
        boolean enforced,
        long limit,
        long remaining,
        long retryAfterSeconds,
        long resetAfterSeconds) {

    public static RateLimitDecision bypassed(long limit) {
        return new RateLimitDecision(true, false, limit, limit, 0L, 0L);
    }
}
