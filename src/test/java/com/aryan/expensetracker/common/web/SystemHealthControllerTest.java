package com.aryan.expensetracker.common.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aryan.expensetracker.common.exception.GlobalExceptionHandler;
import com.aryan.expensetracker.config.SecurityConfig;
import com.aryan.expensetracker.ratelimit.RateLimitDecision;
import com.aryan.expensetracker.ratelimit.RateLimiter;
import com.aryan.expensetracker.security.JwtAccessDeniedHandler;
import com.aryan.expensetracker.security.JwtAuthenticationEntryPoint;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.TokenStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = SystemHealthController.class)
@Import({
    SecurityConfig.class,
    JwtService.class,
    JwtAuthenticationEntryPoint.class,
    JwtAccessDeniedHandler.class,
    CorrelationIdFilter.class,
    GlobalExceptionHandler.class
})
class SystemHealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenStore tokenStore;

    @MockitoBean
    private RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        when(rateLimiter.tryConsume(any(), any(), any())).thenReturn(RateLimitDecision.bypassed(120L));
    }

    @Test
    void pingReturnsOkWithCorrelationHeader() throws Exception {
        mockMvc.perform(get("/api/v1/system/ping")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "day1-check-01"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "day1-check-01"))
                .andExpect(jsonPath("$.service").value("expense-tracker-api"))
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.correlationId").value("day1-check-01"));
    }

    @Test
    void pingSimulateErrorReturnsRfc7807ProblemDetail() throws Exception {
        mockMvc.perform(get("/api/v1/system/ping")
                        .param("simulateError", "true")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "err-trace-99"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, "err-trace-99"))
                .andExpect(jsonPath("$.title").value("Business Rule Violation"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errorCode").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.correlationId").value("err-trace-99"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void unauthenticatedProtectedRouteIsRejectedWithUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/expenses")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }
}
