package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when input violates domain rules beyond bean-level syntactic validation.
 */
public class BusinessValidationException extends AppException {

    public BusinessValidationException(String message) {
        super(HttpStatus.BAD_REQUEST, ErrorCode.BUSINESS_RULE_VIOLATION, message);
    }
}
