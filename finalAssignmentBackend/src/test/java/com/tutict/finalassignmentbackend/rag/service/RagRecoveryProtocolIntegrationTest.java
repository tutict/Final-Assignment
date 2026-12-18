package com.tutict.finalassignmentbackend.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.tutict.finalassignmentbackend.ai.rag.config.RagChunkIndexMapping;
import com.tutict.finalassignmentbackend.ai.rag.retrieval.EmbeddingProvider;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.rag.config.RagProperties;
import com.tutict.finalassignmentbackend.rag.dto.RagSourceDocument;
import com.tutict.finalassignmentbackend.rag.embedding.RagChunkVectorIndexService;
import com.tutict.finalassignmentbackend.rag.embedding.RagEmbeddingService;
import com.tutict.finalassignmentbackend.rag.entity.*;
import com.tutict.finalassignmentbackend.rag.indexing.RagIndexMaintenanceService;
import com.tutict.finalassignmentbackend.rag.mapper.*;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagRecoveryProtocolIntegrationTest extends BaseIntegrationTest {
    @Autowired RagIndexingService indexing;
    @Autowired RagDocumentMapper documents;
    @Autowired RagChunkMapper chunks;
    @Autowired RagEmbeddingTaskMapper tasks;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    private final RagChunkVectorIndexService vectors = mock(RagChunkVectorIndexService.class);
    private RagSourceDocument source;
    private String documentId;
    private String chunkId;
    private String taskId;

    @BeforeEach
    void createOwnedFixture() {
        source = new RagSourceDocument("MANUAL", "s18_rag_recovery", UUID.randomUUID().toString(), "v1",
                "recovery fixture", "short content", "ROLE", "", "{}", "content");
        var indexed = indexing.index(source);
        documentId = indexed.document().getId();
        chunkId = indexed.chunks().getFirst().getId();
        taskId = indexed.embeddingTasks().getFirst().getId();
    }

    @AfterEach
    void deleteOnlyOwnedFixture() {
        if (documentId == null) return;
        jdbc.update("DELETE FROM rag_embedding_task WHERE chunk_id IN (SELECT id FROM rag_chunk WHERE document_id=?)", documentId);
        jdbc.update("DELETE FROM rag_chunk WHERE document_id=?", documentId);
        jdbc.update("DELETE FROM rag_document WHERE id=?", documentId);
    }

    @Test
    void unsupportedAclCannotMakeAnExistingRestrictedDocumentPublic() {
        var invalid = new RagSourceDocument(source.sourceType(), source.sourceTable(), source.sourceId(), source.sourceVersion(),
                source.title(), source.content(), "USRE", source.route(), source.metadataJson(), source.sourceField());
        assertThatThrownBy(() -> indexing.index(invalid)).isInstanceOf(IllegalArgumentException.class);
        assertThat(documents.selectById(documentId).getAclScope()).isEqualTo("ROLE");
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("PENDING");
    }

    @Test
    void reindexClearsRetryInMysqlAndPreservesTheAttemptCounter() {
        jdbc.update("UPDATE rag_embedding_task SET status='FAILED', attempt_count=5, next_retry_at=?, last_error='old failure' WHERE id=?",
                LocalDateTime.now().plusDays(1), taskId);
        indexing.index(source);
        var stored = tasks.selectById(taskId);
        assertThat(stored.getStatus()).isEqualTo("PENDING");
        assertThat(stored.getNextRetryAt()).isNull();
        assertThat(stored.getLastError()).isNull();
        assertThat(stored.getAttemptCount()).isEqualTo(5);
        assertThat(worker(boundedTasks(), provider(), chunks).processPendingBatch(1).succeededTasks()).isEqualTo(1);
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(6);
    }

    @Test
    void adminRequeuePreservesCounterAndClearsRetryInMysql() {
        jdbc.update("UPDATE rag_embedding_task SET status='POISONED', attempt_count=6, next_retry_at=?, last_error='old failure' WHERE id=?",
                LocalDateTime.now().plusDays(1), taskId);
        RagChunkMapper boundedChunks = mock(RagChunkMapper.class, AdditionalAnswers.delegatesTo(chunks));
        doAnswer(call -> {
            QueryWrapper<RagChunk> query = call.getArgument(0);
            return chunks.selectList(query.eq("id", chunkId));
        }).when(boundedChunks).selectList(any(QueryWrapper.class));
        RagProperties properties = properties();
        var result = new RagIndexMaintenanceService(null, new RagChunkIndexMapping(properties), boundedChunks, tasks, properties)
                .requeueEmbeddingTasks(1);
        assertThat(result.requeuedTasks()).isEqualTo(1);
        assertThat(result.createdTasks()).isZero();
        var stored = tasks.selectById(taskId);
        assertThat(stored.getAttemptCount()).isEqualTo(6);
        assertThat(stored.getNextRetryAt()).isNull();
        assertThat(stored.getLastError()).isNull();
    }

    @Test
    void expiredRunningLeaseIsRecoveredAndFreshLeaseIsNotSelected() {
        runningLease(1, LocalDateTime.now());
        var provider = provider();
        assertThat(worker(boundedTasks(), provider, chunks).processPendingBatch(1).selectedTasks()).isZero();
        verify(provider, never()).embed(anyString());
        runningLease(1, LocalDateTime.now().minusMinutes(20));
        assertThat(worker(boundedTasks(), provider, chunks).processPendingBatch(1).succeededTasks()).isEqualTo(1);
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(2);
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(chunks.selectById(chunkId).getStatus()).isEqualTo("EMBEDDED");
    }

    @Test
    void exhaustedLeaseBecomesTerminalWithoutCallingTheModel() {
        runningLease(3, LocalDateTime.now().minusMinutes(20));
        var provider = provider();
        worker(boundedTasks(), provider, chunks).processPendingBatch(1);
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("POISONED");
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(3);
        assertThat(tasks.selectById(taskId).getNextRetryAt()).isNull();
        verify(provider, never()).embed(anyString());
    }

    @Test
    void onlyOneOfTwoWorkersCanRecoverTheSameObservedLease() throws Exception {
        runningLease(1, LocalDateTime.now().minusMinutes(20));
        RagEmbeddingTaskMapper bounded = boundedTasks();
        CyclicBarrier selection = new CyclicBarrier(2);
        CyclicBarrier observation = new CyclicBarrier(2);
        doAnswer(call -> {
            QueryWrapper<RagEmbeddingTask> query = call.getArgument(0);
            var selected = tasks.selectList(query.eq("id", taskId));
            selection.await(10, TimeUnit.SECONDS);
            return selected;
        }).when(bounded).selectList(any(QueryWrapper.class));
        doAnswer(call -> {
            var observed = tasks.selectById((String) call.getArgument(0));
            observation.await(10, TimeUnit.SECONDS);
            return observed;
        }).when(bounded).selectById(anyString());
        var provider = provider();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> worker(bounded, provider, chunks).processPendingBatch(1));
            var second = pool.submit(() -> worker(bounded, provider, chunks).processPendingBatch(1));
            assertThat(first.get(20, TimeUnit.SECONDS).succeededTasks() + second.get(20, TimeUnit.SECONDS).succeededTasks()).isEqualTo(1);
        }
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(2);
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("SUCCEEDED");
        verify(vectors).index(any(), any(), any(), anyString(), anyString());
    }

    @Test
    void oldWorkerCannotPublishAfterANewerWorkerRecoversItsLease() throws Exception {
        CountDownLatch embeddingStarted = new CountDownLatch(1);
        CountDownLatch finishOldEmbedding = new CountDownLatch(1);
        var oldProvider = provider();
        doAnswer(call -> {
            embeddingStarted.countDown();
            if (!finishOldEmbedding.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test synchronization timed out");
            return new float[]{1, 0, 0};
        }).when(oldProvider).embed(anyString());
        var newProvider = provider();
        doReturn(new float[]{0, 1, 0}).when(newProvider).embed(anyString());
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var oldResult = pool.submit(() -> worker(boundedTasks(), oldProvider, chunks).processPendingBatch(1));
            try {
                assertThat(embeddingStarted.await(10, TimeUnit.SECONDS)).isTrue();
                jdbc.update("UPDATE rag_embedding_task SET updated_at=? WHERE id=?", LocalDateTime.now().minusMinutes(20), taskId);
                assertThat(worker(boundedTasks(), newProvider, chunks).processPendingBatch(1).succeededTasks()).isEqualTo(1);
            } finally {
                finishOldEmbedding.countDown();
            }
            assertThat(oldResult.get(10, TimeUnit.SECONDS).succeededTasks()).isZero();
        }
        ArgumentCaptor<float[]> published = ArgumentCaptor.forClass(float[].class);
        verify(vectors).index(any(), any(), published.capture(), anyString(), anyString());
        assertThat(published.getValue()).containsExactly(0, 1, 0);
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(2);
    }

    @Test
    void failedPublicationRollsBackTentativeSuccessBeforeRecordingFailure() {
        doAnswer(call -> {
            assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("SUCCEEDED");
            throw new IllegalStateException("vector index unavailable");
        }).when(vectors).index(any(), any(), any(), anyString(), anyString());
        assertThat(worker(boundedTasks(), provider(), chunks).processPendingBatch(1).failedTasks()).isEqualTo(1);
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("FAILED");
        assertThat(tasks.selectById(taskId).getNextRetryAt()).isAfter(LocalDateTime.now());
        assertThat(chunks.selectById(chunkId).getStatus()).isEqualTo("PENDING_EMBEDDING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedOrMissingChunkWriteDoesNotLeaveATerminalSuccess(boolean missing) {
        RagChunkMapper failingChunks = mock(RagChunkMapper.class, AdditionalAnswers.delegatesTo(chunks));
        if (missing) doReturn(0).when(failingChunks).updateById(any(RagChunk.class));
        else doThrow(new IllegalStateException("chunk write failed")).when(failingChunks).updateById(any(RagChunk.class));
        assertThat(worker(boundedTasks(), provider(), failingChunks).processPendingBatch(1).succeededTasks()).isZero();
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("FAILED");
        assertThat(chunks.selectById(chunkId).getStatus()).isEqualTo("PENDING_EMBEDDING");
    }

    private RagEmbeddingTaskMapper boundedTasks() {
        RagEmbeddingTaskMapper bounded = mock(RagEmbeddingTaskMapper.class, AdditionalAnswers.delegatesTo(tasks));
        doAnswer(call -> {
            QueryWrapper<RagEmbeddingTask> query = call.getArgument(0);
            return tasks.selectList(query.eq("id", taskId));
        }).when(bounded).selectList(any(QueryWrapper.class));
        return bounded;
    }

    private RagEmbeddingService worker(RagEmbeddingTaskMapper mapper, EmbeddingProvider provider, RagChunkMapper chunkMapper) {
        return new RagEmbeddingService(mapper, chunkMapper, documents, provider, vectors, properties(), transactions);
    }

    private EmbeddingProvider provider() {
        EmbeddingProvider provider = mock(EmbeddingProvider.class);
        when(provider.providerName()).thenReturn("ollama");
        when(provider.modelName()).thenReturn("nomic-embed-text");
        when(provider.embed(anyString())).thenReturn(new float[]{1, 0, 0});
        return provider;
    }

    private RagProperties properties() {
        RagProperties properties = new RagProperties();
        properties.setEnabled(true);
        properties.getEmbedding().setEnabled(true);
        properties.getEmbedding().setDimensions(3);
        return properties;
    }

    private void runningLease(int attempts, LocalDateTime updated) {
        jdbc.update("UPDATE rag_embedding_task SET status='RUNNING', attempt_count=?, updated_at=? WHERE id=?", attempts, updated, taskId);
    }
}
