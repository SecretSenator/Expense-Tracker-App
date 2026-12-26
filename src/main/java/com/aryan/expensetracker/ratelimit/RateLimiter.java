package com.aryan.expensetracker.ratelimit;

import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;

/**
 * Evaluates distributed rate-limit quotas for an identified caller and policy.
 */
public interface RateLimiter {

    RateLimitDecision tryConsume(String policyName, String subject, PolicyConfig policy);
}
