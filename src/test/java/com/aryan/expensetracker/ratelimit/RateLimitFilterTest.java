package com.aryan.expensetracker.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.common.web.CorrelationIdFilter;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import com.aryan.expensetracker.security.UserPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

class RateLimitFilterTest {

    private RateLimiter rateLimiter;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        rateLimiter = mock(RateLimiter.class);
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void enforcesAuthPolicyByClientIpAndEmits429ProblemDetailWithRetryAfter() throws Exception {
        RateLimitProperties props = new RateLimitProperties(
                true,
                false,
                new PolicyConfig(10, Duration.ofMinutes(1)),
                new PolicyConfig(30, Duration.ofMinutes(1)),
                new PolicyConfig(120, Duration.ofMinutes(1)));
        RateLimitFilter filter = new RateLimitFilter(rateLimiter, props, objectMapper);

        when(rateLimiter.tryConsume(eq("auth"), eq("ip:192.168.1.50"), any()))
                .thenReturn(new RateLimitDecision(true, true, 10L, 9L, 0L, 6L))
                .thenReturn(new RateLimitDecision(false, true, 10L, 0L, 12L, 60L));

        MockHttpServletRequest req1 = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req1.setRemoteAddr("192.168.1.50");
        req1.addHeader("X-Forwarded-For", "10.0.0.99"); // ignored because trustForwardedHeaders=false
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        MockFilterChain chain1 = new MockFilterChain();

        filter.doFilter(req1, res1, chain1);
        assertThat(chain1.getRequest()).isNotNull();
        assertThat(res1.getHeader(RateLimitFilter.HEADER_LIMIT)).isEqualTo("10");
        assertThat(res1.getHeader(RateLimitFilter.HEADER_REMAINING)).isEqualTo("9");
        assertThat(res1.getHeader(RateLimitFilter.HEADER_RESET)).isEqualTo("6");

        MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY, "rl-corr-429");
        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req2.setRemoteAddr("192.168.1.50");
        MockHttpServletResponse res2 = new MockHttpServletResponse();
        MockFilterChain chain2 = new MockFilterChain();

        filter.doFilter(req2, res2, chain2);
        assertThat(chain2.getRequest()).isNull(); // short-circuited
        assertThat(res2.getStatus()).isEqualTo(429);
        assertThat(res2.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(res2.getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("12");
        assertThat(res2.getHeader(RateLimitFilter.HEADER_REMAINING)).isEqualTo("0");

        JsonNode body = objectMapper.readTree(res2.getContentAsString());
        assertThat(body.get("errorCode").asText()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(body.get("retryAfterSeconds").asLong()).isEqualTo(12L);
        assertThat(body.get("correlationId").asText()).isEqualTo("rl-corr-429");
    }

    @Test
    void routesAuthenticatedExpensesByUserIdAndSkipsHealthAndOptions() throws Exception {
        RateLimitProperties props = new RateLimitProperties(true, true, null, null, null);
        RateLimitFilter filter = new RateLimitFilter(rateLimiter, props, objectMapper);

        User user = new User("user@example.com", "hash", "User", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 42L);
        UserPrincipal principal = UserPrincipal.fromUser(user);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));

        when(rateLimiter.tryConsume(any(), any(), any()))
                .thenReturn(new RateLimitDecision(true, true, 30L, 29L, 0L, 2L));

        MockHttpServletRequest postExpense = new MockHttpServletRequest("POST", "/api/v1/expenses");
        filter.doFilter(postExpense, new MockHttpServletResponse(), new MockFilterChain());
        verify(rateLimiter).tryConsume("expenses-write", "user:42", props.expensesWrite());

        MockHttpServletRequest getFeed = new MockHttpServletRequest("GET", "/api/v1/expenses/feed");
        filter.doFilter(getFeed, new MockHttpServletResponse(), new MockFilterChain());
        verify(rateLimiter).tryConsume("expenses-read", "user:42", props.expensesRead());

        // Forwarded header used when trustForwardedHeaders=true on public auth route
        MockHttpServletRequest registerReq = new MockHttpServletRequest("POST", "/api/v1/auth/register");
        registerReq.setRemoteAddr("10.0.0.1");
        registerReq.addHeader("X-Forwarded-For", "203.0.113.9, 10.0.0.1");
        filter.doFilter(registerReq, new MockHttpServletResponse(), new MockFilterChain());
        verify(rateLimiter).tryConsume("auth", "ip:203.0.113.9", props.auth());

        // Health & OPTIONS bypass rate limiting
        RateLimiter untouched = mock(RateLimiter.class);
        RateLimitFilter cleanFilter = new RateLimitFilter(untouched, props, objectMapper);
        cleanFilter.doFilter(new MockHttpServletRequest("GET", "/actuator/health"),
                new MockHttpServletResponse(), new MockFilterChain());
        cleanFilter.doFilter(new MockHttpServletRequest("OPTIONS", "/api/v1/expenses"),
                new MockHttpServletResponse(), new MockFilterChain());
        verifyNoInteractions(untouched);
    }
}
