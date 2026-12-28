package com.aryan.expensetracker.ratelimit;

import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ProblemDetailFactory;
import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import com.aryan.expensetracker.security.UserPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces distributed Redis rate limits on {@code /api/v1/auth/**} and core expense/budget/category
 * endpoints, returning {@code X-RateLimit-*} headers and RFC 7807 {@code 429 Too Many Requests}
 * responses with {@code Retry-After}.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String HEADER_LIMIT = "X-RateLimit-Limit";
    public static final String HEADER_REMAINING = "X-RateLimit-Remaining";
    public static final String HEADER_RESET = "X-RateLimit-Reset";

    static final String POLICY_AUTH = "auth";
    static final String POLICY_EXPENSES_WRITE = "expenses-write";
    static final String POLICY_EXPENSES_READ = "expenses-read";

    private record PolicySelection(String policyName, PolicyConfig policyConfig, boolean preferUserIdentity) {
    }

    private final RateLimiter rateLimiter;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(
            RateLimiter rateLimiter,
            RateLimitProperties properties,
            ObjectMapper objectMapper) {
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        if (!properties.isEnabled() || HttpMethod.OPTIONS.matches(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = extractNormalizedPath(request);
        PolicySelection selection = selectPolicy(path, request.getMethod());
        if (selection == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String subject = resolveSubject(request, selection.preferUserIdentity());
        RateLimitDecision decision = rateLimiter.tryConsume(
                selection.policyName(), subject, selection.policyConfig());
        if (decision == null) {
            decision = RateLimitDecision.bypassed(selection.policyConfig().capacity());
        }

        if (decision.enforced()) {
            response.setHeader(HEADER_LIMIT, String.valueOf(decision.limit()));
            response.setHeader(HEADER_REMAINING, String.valueOf(decision.remaining()));
            response.setHeader(HEADER_RESET, String.valueOf(decision.resetAfterSeconds()));
        }

        if (!decision.allowed()) {
            writeRateLimitExceededResponse(request, response, selection.policyName(), decision);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private PolicySelection selectPolicy(String path, String method) {
        if (matchesPrefix(path, "/api/v1/auth")) {
            // Public credential endpoints always limit by IP so invalid Bearer tokens cannot evade brute-force caps.
            boolean authenticatedAuthEndpoint = path.equals("/api/v1/auth/logout")
                    || path.equals("/api/v1/auth/me");
            return new PolicySelection(POLICY_AUTH, properties.auth(), authenticatedAuthEndpoint);
        }

        if (matchesPrefix(path, "/api/v1/expenses")
                || matchesPrefix(path, "/api/v1/budgets")
                || matchesPrefix(path, "/api/v1/categories")) {
            boolean isRead = HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method);
            return isRead
                    ? new PolicySelection(POLICY_EXPENSES_READ, properties.expensesRead(), true)
                    : new PolicySelection(POLICY_EXPENSES_WRITE, properties.expensesWrite(), true);
        }

        return null;
    }

    private String resolveSubject(HttpServletRequest request, boolean preferUserIdentity) {
        if (preferUserIdentity) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.getPrincipal() instanceof UserPrincipal principal) {
                return "user:" + principal.getId();
            }
        }
        return "ip:" + resolveClientIp(request);
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (properties.isTrustForwardedHeaders()) {
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                int commaIdx = forwardedFor.indexOf(',');
                String firstHop = commaIdx > 0 ? forwardedFor.substring(0, commaIdx) : forwardedFor;
                String trimmed = firstHop.trim();
                if (!trimmed.isEmpty()) {
                    return trimmed;
                }
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr.trim() : "unknown";
    }

    private void writeRateLimitExceededResponse(
            HttpServletRequest request,
            HttpServletResponse response,
            String policyName,
            RateLimitDecision decision) throws IOException {
        String detail = "Rate limit exceeded for " + policyName + " requests. Retry after "
                + decision.retryAfterSeconds() + " second(s).";

        ProblemDetail problem = ProblemDetailFactory.create(
                HttpStatus.TOO_MANY_REQUESTS,
                ErrorCode.RATE_LIMIT_EXCEEDED,
                detail,
                request);
        problem.setProperty("retryAfterSeconds", decision.retryAfterSeconds());

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private static String extractNormalizedPath(HttpServletRequest request) {
        String requestUri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (requestUri == null) {
            return "";
        }
        if (contextPath != null && !contextPath.isEmpty() && requestUri.startsWith(contextPath)) {
            return requestUri.substring(contextPath.length());
        }
        return requestUri;
    }

    private static boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
