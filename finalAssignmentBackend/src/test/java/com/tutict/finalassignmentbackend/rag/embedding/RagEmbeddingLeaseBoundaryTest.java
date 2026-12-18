package com.tutict.finalassignmentbackend.rag.embedding;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentbackend.ai.rag.retrieval.EmbeddingProvider;
import com.tutict.finalassignmentbackend.rag.config.RagProperties;
import com.tutict.finalassignmentbackend.rag.entity.*;
import com.tutict.finalassignmentbackend.rag.mapper.*;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagEmbeddingLeaseBoundaryTest {
    @Test
    void zeroLeaseDurationIsRejectedAtTheConfigurationBoundary() {
        RagProperties properties = new RagProperties();
        properties.getEmbedding().setLeaseDuration(java.time.Duration.ZERO);
        assertThatThrownBy(() -> new RagEmbeddingService(mock(RagEmbeddingTaskMapper.class), mock(RagChunkMapper.class),
                mock(RagDocumentMapper.class), mock(EmbeddingProvider.class), mock(RagChunkVectorIndexService.class),
                properties, mock(org.springframework.transaction.PlatformTransactionManager.class)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("lease-duration");
    }
    @Test
    void pendingSelectionIncludesExpiredRunningLeases() {
        Fixture f = new Fixture("PENDING", 0, LocalDateTime.now());
        when(f.tasks.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        f.worker.processPendingBatch(10);
        ArgumentCaptor<QueryWrapper<RagEmbeddingTask>> query = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(f.tasks).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("updated_at");
        assertThat(query.getValue().getParamNameValuePairs().values()).contains("RUNNING");
    }

    @Test
    void expiredRunningTaskIsReclaimedWithAnIncrementedAttempt() {
        Fixture f = new Fixture("RUNNING", 1, LocalDateTime.now().minusHours(1));
        assertThat(f.worker.processPendingBatch(10).succeededTasks()).isEqualTo(1);
        assertThat(f.task.getAttemptCount()).isEqualTo(2);
        ArgumentCaptor<UpdateWrapper<RagEmbeddingTask>> update = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(f.tasks, atLeastOnce()).update(isNull(), update.capture());
        assertThat(update.getAllValues().getFirst().getSqlSegment()).contains("updated_at");
    }

    @Test
    void freshRunningLeaseIsNotStolen() {
        Fixture f = new Fixture("RUNNING", 1, LocalDateTime.now());
        assertThat(f.worker.processPendingBatch(10).succeededTasks()).isZero();
        verify(f.provider, never()).embed(anyString());
        verify(f.tasks, never()).update(isNull(), any(UpdateWrapper.class));
    }

    @Test
    void exhaustedExpiredLeaseBecomesPoisonedWithoutAnotherModelCall() {
        Fixture f = new Fixture("RUNNING", 3, LocalDateTime.now().minusHours(1));
        f.worker.processPendingBatch(10);
        ArgumentCaptor<UpdateWrapper<RagEmbeddingTask>> update = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(f.tasks).update(isNull(), update.capture());
        assertThat(update.getValue().getParamNameValuePairs().values()).contains("POISONED");
        assertThat(update.getValue().getSqlSegment()).contains("updated_at", "attempt_count");
        verify(f.provider, never()).embed(anyString());
    }

    @Test
    void lostCompletionFencePreventsVectorPublication() {
        Fixture f = new Fixture("PENDING", 0, LocalDateTime.now());
        when(f.tasks.update(isNull(), any(UpdateWrapper.class))).thenReturn(1, 0);
        assertThat(f.worker.processPendingBatch(10).succeededTasks()).isZero();
        verify(f.vectors, never()).index(any(), any(), any(), anyString(), anyString());
        verify(f.chunks, never()).updateById(any(RagChunk.class));
    }

    private static class Fixture {
        final RagEmbeddingTaskMapper tasks = mock(RagEmbeddingTaskMapper.class);
        final RagChunkMapper chunks = mock(RagChunkMapper.class);
        final EmbeddingProvider provider = mock(EmbeddingProvider.class);
        final RagChunkVectorIndexService vectors = mock(RagChunkVectorIndexService.class);
        final RagEmbeddingTask task = new RagEmbeddingTask();
        final RagEmbeddingService worker;
        Fixture(String status, int attempts, LocalDateTime updated) {
            task.setId("task");
            task.setChunkId("chunk");
            task.setStatus(status);
            task.setAttemptCount(attempts);
            task.setUpdatedAt(updated);
            task.setCreatedAt(updated.minusHours(1));
            RagChunk chunk = new RagChunk();
            chunk.setId("chunk");
            chunk.setDocumentId("document");
            chunk.setContent("content");
            chunk.setContentHash("hash");
            RagDocument document = new RagDocument();
            document.setId("document");
            RagDocumentMapper documents = mock(RagDocumentMapper.class);
            when(tasks.selectList(any(QueryWrapper.class))).thenReturn(List.of(task));
            when(tasks.selectById(anyString())).thenReturn(task);
            when(tasks.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
            when(chunks.selectById(anyString())).thenReturn(chunk);
            when(chunks.updateById(any(RagChunk.class))).thenReturn(1);
            when(documents.selectById(anyString())).thenReturn(document);
            when(provider.providerName()).thenReturn("test");
            when(provider.modelName()).thenReturn("model");
            when(provider.embed(anyString())).thenReturn(new float[]{1, 0, 0});
            RagProperties properties = new RagProperties();
            properties.setEnabled(true);
            properties.getEmbedding().setEnabled(true);
            worker = new RagEmbeddingService(tasks, chunks, documents, provider, vectors, properties,
                    mock(org.springframework.transaction.PlatformTransactionManager.class));
        }
    }
}
