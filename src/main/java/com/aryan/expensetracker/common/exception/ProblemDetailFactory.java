package com.aryan.expensetracker.common.exception;

import com.aryan.expensetracker.common.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * Shared builder for RFC 7807 {@link ProblemDetail} payloads across MVC exception advice
 * and Spring Security filter-chain error handlers.
 */
public final class ProblemDetailFactory {

    private static final String ERROR_TYPE_PREFIX = "urn:expense-tracker:error:";

    private ProblemDetailFactory() {
    }

    public static ProblemDetail create(
            HttpStatus status,
            ErrorCode errorCode,
            String detail,
            HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(errorCode.getTitle());
        problem.setType(URI.create(ERROR_TYPE_PREFIX + errorCode.getSlug()));
        if (request != null && request.getRequestURI() != null) {
            problem.setInstance(URI.create(request.getRequestURI()));
        }
        problem.setProperty("errorCode", errorCode.name());
        problem.setProperty("timestamp", Instant.now());

        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}
