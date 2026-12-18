package com.aryan.expensetracker.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.domain.entity.Role;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

class JwtAuthenticationFilterTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("test-secret-key-for-expense-tracker-jwt-256-bits".getBytes());

    private JwtService jwtService;
    private TokenStore tokenStore;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        JwtProperties props = new JwtProperties("expense-tracker-api", TEST_SECRET, 900_000L, 604_800_000L);
        jwtService = new JwtService(props, Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC));
        tokenStore = mock(TokenStore.class);
        filter = new JwtAuthenticationFilter(jwtService, tokenStore);
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void authenticatesValidTokenAndCleansUpMdcAfterChain() throws Exception {
        UserPrincipal user = new UserPrincipal(
                7L, "user@example.com", "", "User", Role.ROLE_USER, true, null, null, null);
        JwtService.GeneratedToken token = jwtService.generateAccessToken(user, "sid-7");
        when(tokenStore.isJtiBlacklisted(token.jti())).thenReturn(false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token.token());
        MockHttpServletResponse response = new MockHttpServletResponse();

        StringBuilder observedUserIdInChain = new StringBuilder();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                observedUserIdInChain.append(MDC.get(JwtAuthenticationFilter.USER_ID_MDC_KEY));
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
                assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                        .isInstanceOf(UserPrincipal.class);
                super.doFilter(req, res);
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(observedUserIdInChain.toString()).isEqualTo("7");
        assertThat(MDC.get(JwtAuthenticationFilter.USER_ID_MDC_KEY)).isNull();
    }

    @Test
    void rejectsBlacklistedTokenAndRecordsErrorAttribute() throws Exception {
        UserPrincipal user = new UserPrincipal(
                7L, "user@example.com", "", "User", Role.ROLE_USER, true, null, null, null);
        JwtService.GeneratedToken token = jwtService.generateAccessToken(user, "sid-7");
        when(tokenStore.isJtiBlacklisted(token.jti())).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token.token());

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isEqualTo("Token has been revoked.");
    }

    @Test
    void failsClosedWhenRedisIsUnavailable() throws Exception {
        UserPrincipal user = new UserPrincipal(
                7L, "user@example.com", "", "User", Role.ROLE_USER, true, null, null, null);
        JwtService.GeneratedToken token = jwtService.generateAccessToken(user, "sid-7");
        when(tokenStore.isJtiBlacklisted(token.jti())).thenThrow(new QueryTimeoutException("Redis down"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token.token());

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isEqualTo("Token verification is temporarily unavailable.");
    }
}
