package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Base runtime exception carrying HTTP status and machine-readable {@link ErrorCode}.
 */
public abstract class AppException extends RuntimeException {

    private final HttpStatus status;
    private final ErrorCode errorCode;

    protected AppException(HttpStatus status, ErrorCode errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
