package com.aryan.expensetracker.expense.dto;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;

/**
 * Opaque URL-safe keyset cursor encoding {@code (expenseDate, id)} for deterministic
 * descending expense feeds without {@code OFFSET} degradation.
 */
public record ExpenseCursor(LocalDate expenseDate, Long id) {

    private static final String VERSION_PREFIX = "v1";
    private static final int MAX_ENCODED_LENGTH = 128;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public ExpenseCursor {
        if (expenseDate == null || id == null || id <= 0) {
            throw new BusinessValidationException("Invalid pagination cursor.");
        }
    }

    public String encode() {
        String raw = VERSION_PREFIX + ":" + expenseDate + ":" + id;
        return ENCODER.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static ExpenseCursor decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        String trimmed = cursor.trim();
        if (trimmed.length() > MAX_ENCODED_LENGTH) {
            throw new BusinessValidationException("Invalid pagination cursor.");
        }
        try {
            byte[] decodedBytes = DECODER.decode(trimmed);
            String raw = new String(decodedBytes, StandardCharsets.UTF_8);
            String[] parts = raw.split(":", -1);
            if (parts.length != 3 || !VERSION_PREFIX.equals(parts[0])) {
                throw new BusinessValidationException("Invalid pagination cursor.");
            }
            LocalDate date = LocalDate.parse(parts[1]);
            long id = Long.parseLong(parts[2]);
            return new ExpenseCursor(date, id);
        } catch (BusinessValidationException ex) {
            throw ex;
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new BusinessValidationException("Invalid pagination cursor.");
        }
    }
}
