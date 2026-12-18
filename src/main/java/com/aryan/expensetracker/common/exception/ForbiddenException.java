package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an authenticated principal lacks permission or ownership for the target resource.
 */
public class ForbiddenException extends AppException {

    public ForbiddenException(String message) {
        super(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED, message);
    }
}
