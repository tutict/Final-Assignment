package com.tutict.finalassignmentbackend.rag.embedding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentbackend.ai.rag.retrieval.EmbeddingProvider;
import com.tutict.finalassignmentbackend.rag.config.RagProperties;
import com.tutict.finalassignmentbackend.rag.entity.RagChunk;
import com.tutict.finalassignmentbackend.rag.entity.RagDocument;
import com.tutict.finalassignmentbackend.rag.entity.RagEmbeddingTask;
import com.tutict.finalassignmentbackend.rag.mapper.RagChunkMapper;
import com.tutict.finalassignmentbackend.rag.mapper.RagDocumentMapper;
import com.tutict.finalassignmentbackend.rag.mapper.RagEmbeddingTaskMapper;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class RagEmbeddingServiceFencingTest {

    @Test
    void workerThatLosesClaimDoesNotEmbedIndexOrWriteChunk() {
        Fixture f = new Fixture();
        when(f.taskMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        RagEmbeddingService.RagEmbeddingBatchResult result = f.service.processPendingBatch(10);

        assertThat(result.succeededTasks()).isZero();
        verify(f.provider, never()).embed(anyString());
        verify(f.vectorIndexService, never()).index(any(), any(), any(), anyString(), anyString());
        verify(f.chunkMapper, never()).updateById(any(RagChunk.class));
        verify(f.taskMapper, never()).updateById(any(RagEmbeddingTask.class));
    }

    @Test
    void workerThatLosesCompletionFenceDoesNotMarkChunkEmbedded() {
        Fixture f = new Fixture();
        when(f.taskMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1, 0);
        when(f.provider.embed(anyString())).thenReturn(new float[] {1, 0, 0});

        RagEmbeddingService.RagEmbeddingBatchResult result = f.service.processPendingBatch(10);

        assertThat(result.succeededTasks()).isZero();
        verify(f.chunkMapper, never()).updateById(any(RagChunk.class));
        verify(f.taskMapper, never()).updateById(any(RagEmbeddingTask.class));
    }

    @Test
    void workerThatLosesFenceOnFailureDoesNotUseUnconditionalOverwrite() {
        Fixture f = new Fixture();
        when(f.taskMapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1, 0);
        when(f.provider.embed(anyString())).thenThrow(new IllegalStateException("provider down"));

        f.service.processPendingBatch(10);

        verify(f.taskMapper, times(2)).update(isNull(), any(UpdateWrapper.class));
        verify(f.taskMapper, never()).updateById(any(RagEmbeddingTask.class));
    }

    private static final class Fixture {
        final RagEmbeddingTaskMapper taskMapper = mock(RagEmbeddingTaskMapper.class);
        final RagChunkMapper chunkMapper = mock(RagChunkMapper.class);
        final RagDocumentMapper documentMapper = mock(RagDocumentMapper.class);
        final EmbeddingProvider provider = mock(EmbeddingProvider.class);
        final RagChunkVectorIndexService vectorIndexService = mock(RagChunkVectorIndexService.class);
        final RagEmbeddingService service;

        Fixture() {
            RagProperties properties = new RagProperties();
            properties.setEnabled(true);
            properties.getEmbedding().setEnabled(true);
            properties.getEmbedding().setDimensions(3);
            RagEmbeddingTask task = new RagEmbeddingTask();
            task.setId("task-1");
            task.setChunkId("chunk-1");
            task.setTaskKey("task-1");
            task.setProvider("test");
            task.setModel("test-model");
            task.setStatus("PENDING");
            task.setAttemptCount(0);
            task.setCreatedAt(LocalDateTime.now());
            task.setUpdatedAt(LocalDateTime.now());
            RagChunk chunk = new RagChunk();
            chunk.setId("chunk-1");
            chunk.setDocumentId("doc-1");
            chunk.setContent("content");
            chunk.setContentHash("hash");
            chunk.setSourceField("content");
            chunk.setStatus("PENDING_EMBEDDING");
            RagDocument document = new RagDocument();
            document.setId("doc-1");
            document.setTitle("title");
            when(taskMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(task));
            when(taskMapper.selectById(any(Serializable.class))).thenReturn(task);
            when(chunkMapper.selectById(any(Serializable.class))).thenReturn(chunk);
            when(chunkMapper.updateById(any(RagChunk.class))).thenReturn(1);
            when(documentMapper.selectById(any(Serializable.class))).thenReturn(document);
            when(provider.providerName()).thenReturn("test");
            when(provider.modelName()).thenReturn("test-model");
            this.service = new RagEmbeddingService(
                    taskMapper, chunkMapper, documentMapper, provider, vectorIndexService, properties,
                    mock(org.springframework.transaction.PlatformTransactionManager.class));
        }
    }
}
