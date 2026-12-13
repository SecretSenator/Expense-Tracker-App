package com.aryan.expensetracker.common.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void handlesOptimisticLockingWithConflictStatus() {
        MDC.put("correlationId", "lock-corr-1");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/expenses");

        ProblemDetail problem = handler.handleOptimisticLock(
                new OptimisticLockingFailureException("version mismatch"), request);

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
        assertThat(problem.getProperties()).containsEntry("errorCode", "OPTIMISTIC_LOCK_CONFLICT");
        assertThat(problem.getProperties()).containsEntry("correlationId", "lock-corr-1");
    }

    @Test
    void handlesResourceNotFoundWithNotFoundStatus() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/expenses/99");

        ProblemDetail problem = handler.handleAppException(
                new ResourceNotFoundException("Expense 99 not found"), request);

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(problem.getDetail()).isEqualTo("Expense 99 not found");
        assertThat(problem.getProperties()).containsEntry("errorCode", "RESOURCE_NOT_FOUND");
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesValidationErrorsWithFieldMap() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/expenses");
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "expenseRequest");
        bindingResult.addError(new FieldError("expenseRequest", "amount", "must be greater than 0"));
        MethodParameter parameter = new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("dummyTarget", String.class), 0);

        ProblemDetail problem = handler.handleMethodArgumentNotValid(
                new MethodArgumentNotValidException(parameter, bindingResult), request);

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(problem.getProperties()).containsEntry("errorCode", "VALIDATION_FAILED");
        Map<String, String> errors = (Map<String, String>) problem.getProperties().get("errors");
        assertThat(errors).containsEntry("amount", "must be greater than 0");
    }

    @SuppressWarnings("unused")
    private void dummyTarget(String input) {
    }
}
