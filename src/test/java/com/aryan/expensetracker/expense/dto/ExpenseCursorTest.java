package com.aryan.expensetracker.expense.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class ExpenseCursorTest {

    @Test
    void roundTripsValidCursor() {
        ExpenseCursor cursor = new ExpenseCursor(LocalDate.of(2026, 12, 22), 987654L);

        String encoded = cursor.encode();
        ExpenseCursor decoded = ExpenseCursor.decode(encoded);

        assertThat(encoded).doesNotContain("=").doesNotContain("+").doesNotContain("/");
        assertThat(decoded).isEqualTo(cursor);
    }

    @Test
    void returnsNullForNullOrBlankCursor() {
        assertThat(ExpenseCursor.decode(null)).isNull();
        assertThat(ExpenseCursor.decode("   ")).isNull();
    }

    @Test
    void rejectsMalformedOrTamperedCursors() {
        String wrongVersion = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v2:2026-12-22:10".getBytes(StandardCharsets.UTF_8));
        String nonPositiveId = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v1:2026-12-22:0".getBytes(StandardCharsets.UTF_8));
        String badDate = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v1:2026-02-31:10".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> ExpenseCursor.decode("!!!not-base64!!!"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> ExpenseCursor.decode(wrongVersion))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> ExpenseCursor.decode(nonPositiveId))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> ExpenseCursor.decode(badDate))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> ExpenseCursor.decode("a".repeat(200)))
                .isInstanceOf(BusinessValidationException.class);
    }
}
