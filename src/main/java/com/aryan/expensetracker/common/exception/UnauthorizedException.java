package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when authentication fails or a bearer/refresh token is missing, invalid, expired, or revoked.
 */
public class UnauthorizedException extends AppException {

    public UnauthorizedException(String message) {
        super(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED, message);
    }
}
