package com.aryan.expensetracker.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a requested domain resource does not exist or is soft-deleted/inaccessible.
 */
public class ResourceNotFoundException extends AppException {

    public ResourceNotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND, message);
    }
}
