package com.tutict.finalassignmentbackend.exception.global;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import java.sql.SQLException;
import static org.assertj.core.api.Assertions.assertThat;

class DataIntegrityClassificationTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void invalidColumnValuesAreBadRequestsWithoutLeakingSql() {
        var result = handler.handleDataIntegrityViolationException(new DataIntegrityViolationException(
                "insert driver", new SQLException("Data truncated for column 'gender' at row 1")));
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(result.getBody().getErrorCode()).isEqualTo("INVALID_ARGUMENT");
        assertThat(result.getBody().getMessage()).doesNotContain("gender", "SQL");
    }

    @Test
    void duplicateKeysRemainConflicts() {
        var result = handler.handleDataIntegrityViolationException(new DuplicateKeyException(
                "insert driver", new SQLException("Duplicate entry for key 'unique_driver_license'")));
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(result.getBody().getErrorCode()).isEqualTo("CONFLICT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Data too long for column", "Data truncated for column"})
    void duplicateValuesCannotImpersonateColumnValidationErrors(String value) {
        SQLException cause = new SQLException("Duplicate entry '" + value + "' for key 'uk_username'");
        for (DataIntegrityViolationException error : new DataIntegrityViolationException[] {
                new DuplicateKeyException("insert user", cause),
                new DataIntegrityViolationException("insert user", cause)
        }) {
            var result = handler.handleDataIntegrityViolationException(error);
            assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(result.getBody().getErrorCode()).isEqualTo("CONFLICT");
        }
    }

    @Test
    void mysqlTruncationPrefixStillReturnsBadRequest() {
        var result = handler.handleDataIntegrityViolationException(new DataIntegrityViolationException(
                "insert driver", new SQLException("Data truncation: Data too long for column 'name' at row 1")));
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(result.getBody().getErrorCode()).isEqualTo("INVALID_ARGUMENT");
    }
}
