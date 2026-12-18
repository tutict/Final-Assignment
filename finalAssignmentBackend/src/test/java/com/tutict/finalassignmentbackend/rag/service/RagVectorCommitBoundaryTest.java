package com.tutict.finalassignmentbackend.rag.service;

import com.tutict.finalassignmentbackend.rag.chunk.Chunker;
import com.tutict.finalassignmentbackend.rag.dto.RagSourceDocument;
import com.tutict.finalassignmentbackend.rag.embedding.RagChunkVectorIndexService;
import com.tutict.finalassignmentbackend.rag.entity.RagDocument;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagVectorCommitBoundaryTest {
    @Test
    void vectorsAreDeletedOnlyAfterCommit() {
        Fixture fixture = new Fixture();
        new TransactionTemplate(new BoundaryTransactionManager()).executeWithoutResult(status -> {
            fixture.service.index(fixture.source);
            verify(fixture.vectors, never()).deleteByChunkId(anyString());
        });
        verify(fixture.vectors).deleteByChunkId("old-chunk");
    }

    @Test
    void rollbackPreservesVectors() {
        Fixture fixture = new Fixture();
        assertThatThrownBy(() -> new TransactionTemplate(new BoundaryTransactionManager()).executeWithoutResult(status -> {
            fixture.service.index(fixture.source);
            throw new IllegalStateException("database rollback");
        })).isInstanceOf(IllegalStateException.class);
        verify(fixture.vectors, never()).deleteByChunkId(anyString());
    }

    private static class Fixture {
        final RagChunkVectorIndexService vectors = mock(RagChunkVectorIndexService.class);
        final RagSourceDocument source = new RagSourceDocument("BUSINESS", "test", "1", "v1", "title", "text", "PUBLIC", "/test", "{}", "content");
        final RagIndexingService service;
        Fixture() {
            RagDocumentService docs = mock(RagDocumentService.class);
            RagChunkService chunks = mock(RagChunkService.class);
            RagDocument document = new RagDocument();
            document.setId("document");
            when(docs.upsert(source)).thenReturn(document);
            when(chunks.findStaleChunkIds(eq("document"), anyList())).thenReturn(List.of("old-chunk"));
            Chunker chunker = mock(Chunker.class);
            when(chunker.chunk(source)).thenReturn(List.of());
            ObjectProvider<RagChunkVectorIndexService> provider = mock(ObjectProvider.class);
            when(provider.getIfAvailable()).thenReturn(vectors);
            service = new RagIndexingService(docs, chunks, mock(RagEmbeddingTaskService.class), chunker, provider);
        }
    }

    private static class BoundaryTransactionManager extends AbstractPlatformTransactionManager {
        protected Object doGetTransaction() { return new Object(); }
        protected void doBegin(Object transaction, TransactionDefinition definition) { }
        protected void doCommit(DefaultTransactionStatus status) { }
        protected void doRollback(DefaultTransactionStatus status) { }
    }
}
