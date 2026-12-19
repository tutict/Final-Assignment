package com.tutict.finalassignmentbackend.rag.service;

import com.tutict.finalassignmentbackend.rag.dto.RagSourceDocument;
import com.tutict.finalassignmentbackend.rag.mapper.RagDocumentMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RagAclScopeBoundaryTest {
    @Test
    void unsupportedExplicitAclIsRejectedBeforeAnyDatabaseAccess() {
        RagDocumentMapper mapper = mock(RagDocumentMapper.class);
        assertThatThrownBy(() -> new RagDocumentService(mapper).upsert(source("USRE")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(mapper);
    }

    @ParameterizedTest
    @ValueSource(strings = {"public", "role", "user", "department"})
    void supportedScopesArePreservedAndNormalized(String scope) {
        var document = new RagDocumentService(mock(RagDocumentMapper.class)).upsert(source(scope));
        assertThat(document.getAclScope()).isEqualTo(scope.toUpperCase(java.util.Locale.ROOT));
    }

    @Test
    void unspecifiedScopeKeepsTheExistingPublicDefault() {
        var document = new RagDocumentService(mock(RagDocumentMapper.class)).upsert(source(null));
        assertThat(document.getAclScope()).isEqualTo("PUBLIC");
    }

    private RagSourceDocument source(String scope) {
        return new RagSourceDocument("MANUAL", "s18_rag_tests", "scope", "v1", "title", "content", scope, "", "{}", "content");
    }
}
