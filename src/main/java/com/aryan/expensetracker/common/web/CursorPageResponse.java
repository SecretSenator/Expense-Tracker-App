package com.aryan.expensetracker.common.web;

import java.util.List;

/**
 * Keyset/cursor pagination envelope avoiding expensive {@code COUNT(*)} scans on large datasets.
 */
public record CursorPageResponse<T>(
        List<T> items,
        String nextCursor,
        boolean hasNext,
        int size) {
}
