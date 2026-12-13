package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown on state conflicts such as duplicate resources, optimistic locking, or idempotency mismatches.
 */
public class ConflictException extends AppException {

    public ConflictException(ErrorCode errorCode, String message) {
        super(HttpStatus.CONFLICT, errorCode, message);
    }
}
