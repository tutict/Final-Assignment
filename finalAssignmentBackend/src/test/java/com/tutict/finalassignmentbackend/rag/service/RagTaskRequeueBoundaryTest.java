package com.tutict.finalassignmentbackend.rag.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentbackend.ai.rag.config.RagChunkIndexMapping;
import com.tutict.finalassignmentbackend.rag.config.RagProperties;
import com.tutict.finalassignmentbackend.rag.entity.RagChunk;
import com.tutict.finalassignmentbackend.rag.entity.RagEmbeddingTask;
import com.tutict.finalassignmentbackend.rag.indexing.RagIndexMaintenanceService;
import com.tutict.finalassignmentbackend.rag.mapper.RagChunkMapper;
import com.tutict.finalassignmentbackend.rag.mapper.RagEmbeddingTaskMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagTaskRequeueBoundaryTest {
    @Test
    void indexingRequeueExplicitlyClearsRetryAndErrorWithoutOverwritingAttemptCounter() {
        RagEmbeddingTaskMapper mapper = mock(RagEmbeddingTaskMapper.class);
        RagEmbeddingTask task = new RagEmbeddingTask();
        task.setId("task");
        task.setStatus("FAILED");
        task.setAttemptCount(5);
        task.setNextRetryAt(LocalDateTime.now().plusDays(1));
        task.setLastError("old error");
        when(mapper.selectById(anyString())).thenReturn(task);
        when(mapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
        RagChunk chunk = new RagChunk();
        chunk.setId("chunk");

        var requeued = new RagEmbeddingTaskService(mapper).ensurePendingTask(chunk);

        ArgumentCaptor<UpdateWrapper<RagEmbeddingTask>> update = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(mapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSet()).contains("next_retry_at", "last_error").doesNotContain("attempt_count");
        assertThat(update.getValue().getParamNameValuePairs().values()).containsNull();
        assertThat(requeued.getAttemptCount()).isEqualTo(5);
        assertThat(requeued.getNextRetryAt()).isNull();
        assertThat(requeued.getLastError()).isNull();
        verify(mapper, never()).updateById(any(RagEmbeddingTask.class));
    }

    @Test
    void administrativeRequeueDoesNotResetTheFencingCounter() {
        RagChunkMapper chunks = mock(RagChunkMapper.class);
        RagEmbeddingTaskMapper tasks = mock(RagEmbeddingTaskMapper.class);
        RagChunk chunk = new RagChunk();
        chunk.setId("chunk");
        when(chunks.selectList(any())).thenReturn(List.of(chunk));
        when(tasks.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);
        RagProperties properties = new RagProperties();
        var maintenance = new RagIndexMaintenanceService(null, new RagChunkIndexMapping(properties), chunks, tasks, properties);

        assertThat(maintenance.requeueEmbeddingTasks(1).requeuedTasks()).isEqualTo(1);
        ArgumentCaptor<UpdateWrapper<RagEmbeddingTask>> update = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(tasks).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSet()).contains("next_retry_at", "last_error").doesNotContain("attempt_count");
        verify(tasks, never()).insert(any(RagEmbeddingTask.class));
    }
}
