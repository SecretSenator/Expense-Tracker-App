package com.aryan.expensetracker.common.web;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lightweight Day 1 verification endpoint for Swagger UI, MDC correlation headers,
 * and RFC 7807 ProblemDetail error responses.
 */
@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Service diagnostics and baseline verification endpoints")
public class SystemHealthController {

    public record SystemPingResponse(
            String service,
            String status,
            String correlationId,
            Instant timestamp) {
    }

    @GetMapping("/ping")
    @Operation(summary = "Ping API", description = "Verifies service availability and correlation ID propagation")
    public SystemPingResponse ping(@RequestParam(defaultValue = "false") boolean simulateError) {
        if (simulateError) {
            throw new BusinessValidationException("Simulated validation failure to verify RFC 7807 ProblemDetail.");
        }
        return new SystemPingResponse(
                "expense-tracker-api",
                "UP",
                MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY),
                Instant.now());
    }
}
