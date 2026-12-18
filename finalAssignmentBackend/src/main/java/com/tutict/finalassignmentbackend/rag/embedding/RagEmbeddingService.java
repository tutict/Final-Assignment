package com.tutict.finalassignmentbackend.rag.embedding;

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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
@ConditionalOnProperty(prefix = "rag.embedding", name = "enabled", havingValue = "true")
public class RagEmbeddingService {

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_SUCCEEDED = "SUCCEEDED";
    private static final String STATUS_FAILED = "FAILED";
    private static final String STATUS_POISONED = "POISONED";

    private final RagEmbeddingTaskMapper taskMapper;
    private final RagChunkMapper chunkMapper;
    private final RagDocumentMapper documentMapper;
    private final EmbeddingProvider embeddingProvider;
    private final RagChunkVectorIndexService vectorIndexService;
    private final RagProperties properties;
    private final Duration leaseDuration;
    private final TransactionTemplate completionTransaction;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public RagEmbeddingService(
            RagEmbeddingTaskMapper taskMapper,
            RagChunkMapper chunkMapper,
            RagDocumentMapper documentMapper,
            EmbeddingProvider embeddingProvider,
            RagChunkVectorIndexService vectorIndexService,
            RagProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.taskMapper = taskMapper;
        this.chunkMapper = chunkMapper;
        this.documentMapper = documentMapper;
        this.embeddingProvider = embeddingProvider;
        this.vectorIndexService = vectorIndexService;
        this.properties = properties;
        this.leaseDuration = properties.getEmbedding().getLeaseDuration();
        if (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative()) {
            throw new IllegalArgumentException("rag.embedding.lease-duration must be positive");
        }
        this.completionTransaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${rag.embedding.poll-interval-ms:30000}")
    public void scheduledProcessPendingBatch() {
        processPendingBatch(properties.getEmbedding().getBatchSize());
    }

    public RagEmbeddingBatchResult processPendingBatch(int requestedLimit) {
        if (!properties.isEnabled() || !properties.getEmbedding().isEnabled()) {
            return new RagEmbeddingBatchResult(0, 0, 0, true, false);
        }
        if (!running.compareAndSet(false, true)) {
            return new RagEmbeddingBatchResult(0, 0, 0, false, true);
        }
        try {
            List<RagEmbeddingTask> tasks = selectPendingTasks(requestedLimit);
            int succeeded = 0;
            int failed = 0;
            for (RagEmbeddingTask task : tasks) {
                if (processTask(task)) {
                    succeeded++;
                } else {
                    failed++;
                }
            }
            return new RagEmbeddingBatchResult(tasks.size(), succeeded, failed, true, false);
        } finally {
            running.set(false);
        }
    }

    private List<RagEmbeddingTask> selectPendingTasks(int requestedLimit) {
        int limit = Math.min(Math.max(1, requestedLimit), 500);
        LocalDateTime now = LocalDateTime.now();
        return taskMapper.selectList(new QueryWrapper<RagEmbeddingTask>()
                .and(candidates -> candidates.in("status", List.of(STATUS_PENDING, STATUS_FAILED))
                        .and(retry -> retry.isNull("next_retry_at").or().le("next_retry_at", now))
                        .or(expired -> expired.eq("status", STATUS_RUNNING)
                                .le("updated_at", now.minus(leaseDuration))))
                .orderByAsc("created_at")
                .last("LIMIT " + limit));
    }

    private boolean processTask(RagEmbeddingTask task) {
        RagEmbeddingTask currentTask = taskMapper.selectById(task.getId());
        if (currentTask == null || !isRunnable(currentTask)) {
            return false;
        }
        int observedAttempts = safeAttemptCount(currentTask);
        LocalDateTime now = LocalDateTime.now();
        boolean recovering = STATUS_RUNNING.equals(currentTask.getStatus());
        if (recovering && observedAttempts >= Math.max(1, properties.getEmbedding().getMaxAttempts())) {
            taskMapper.update(null, new UpdateWrapper<RagEmbeddingTask>()
                    .eq("id", currentTask.getId())
                    .eq("status", STATUS_RUNNING)
                    .eq("attempt_count", observedAttempts)
                    .le("updated_at", now.minus(leaseDuration))
                    .set("status", STATUS_POISONED)
                    .set("last_error", "Embedding lease expired after maximum attempts")
                    .set("next_retry_at", null)
                    .set("updated_at", now));
            return false;
        }
        int claimedAttempt = observedAttempts + 1;
        UpdateWrapper<RagEmbeddingTask> claim = new UpdateWrapper<RagEmbeddingTask>()
                .eq("id", currentTask.getId())
                .eq("status", currentTask.getStatus())
                .eq("attempt_count", observedAttempts)
                .set("status", STATUS_RUNNING)
                .set("provider", embeddingProvider.providerName())
                .set("model", embeddingProvider.modelName())
                .set("attempt_count", claimedAttempt)
                .set("next_retry_at", null)
                .set("last_error", null)
                .set("updated_at", now);
        if (recovering) {
            claim.le("updated_at", now.minus(leaseDuration));
        }
        int claimed = taskMapper.update(null, claim);
        if (claimed == 0) {
            return false;
        }
        currentTask.setStatus(STATUS_RUNNING);
        currentTask.setProvider(embeddingProvider.providerName());
        currentTask.setModel(embeddingProvider.modelName());
        currentTask.setAttemptCount(claimedAttempt);
        currentTask.setNextRetryAt(null);
        currentTask.setLastError(null);
        currentTask.setUpdatedAt(now);
        try {
            RagChunk chunk = chunkMapper.selectById(currentTask.getChunkId());
            if (chunk == null) {
                poison(currentTask, "RAG chunk does not exist: " + currentTask.getChunkId());
                return false;
            }
            RagDocument document = documentMapper.selectById(chunk.getDocumentId());
            if (document == null) {
                poison(currentTask, "RAG document does not exist: " + chunk.getDocumentId());
                return false;
            }
            float[] vector = embeddingProvider.embed(chunk.getContent());
            return markSucceeded(currentTask, document, chunk, vector);
        } catch (RuntimeException error) {
            markFailed(currentTask, error);
            return false;
        }
    }

    private boolean isRunnable(RagEmbeddingTask task) {
        if (STATUS_RUNNING.equals(task.getStatus())) {
            return task.getUpdatedAt() != null && !task.getUpdatedAt().isAfter(LocalDateTime.now().minus(leaseDuration));
        }
        if (!STATUS_PENDING.equals(task.getStatus()) && !STATUS_FAILED.equals(task.getStatus())) {
            return false;
        }
        LocalDateTime nextRetryAt = task.getNextRetryAt();
        return nextRetryAt == null || !nextRetryAt.isAfter(LocalDateTime.now());
    }

    private boolean markSucceeded(RagEmbeddingTask task, RagDocument document, RagChunk chunk, float[] vector) {
        LocalDateTime now = LocalDateTime.now();
        boolean completed = Boolean.TRUE.equals(completionTransaction.execute(status -> {
            int fenced = taskMapper.update(null, new UpdateWrapper<RagEmbeddingTask>()
                    .eq("id", task.getId())
                    .eq("status", STATUS_RUNNING)
                    .eq("attempt_count", safeAttemptCount(task))
                    .set("status", STATUS_SUCCEEDED)
                    .set("last_error", null)
                    .set("next_retry_at", null)
                    .set("updated_at", now));
            if (fenced == 0) {
                return false;
            }
            // The fenced UPDATE holds the task row until this transaction finishes,
            // so a reclaimed/requeued worker cannot publish after a newer owner.
            vectorIndexService.index(document, chunk, vector, embeddingProvider.providerName(), embeddingProvider.modelName());
            chunk.setStatus("EMBEDDED");
            chunk.setEmbeddingModel(embeddingProvider.modelName());
            chunk.setEmbeddingHash(embeddingHash(chunk, vector));
            chunk.setUpdatedAt(now);
            if (chunkMapper.updateById(chunk) != 1) {
                throw new IllegalStateException("RAG chunk completion could not be recorded");
            }
            return true;
        }));
        if (!completed) {
            return false;
        }
        task.setStatus(STATUS_SUCCEEDED);
        task.setLastError(null);
        task.setNextRetryAt(null);
        task.setUpdatedAt(now);

        return true;
    }

    private void markFailed(RagEmbeddingTask task, RuntimeException error) {
        LocalDateTime now = LocalDateTime.now();
        int maxAttempts = Math.max(1, properties.getEmbedding().getMaxAttempts());
        boolean poison = safeAttemptCount(task) >= maxAttempts;
        taskMapper.update(null, new UpdateWrapper<RagEmbeddingTask>()
                .eq("id", task.getId())
                .eq("status", STATUS_RUNNING)
                .eq("attempt_count", safeAttemptCount(task))
                .set("status", poison ? STATUS_POISONED : STATUS_FAILED)
                .set("last_error", clip(error.getMessage()))
                .set("next_retry_at", poison ? null : now.plus(properties.getEmbedding().getRetryDelay()))
                .set("updated_at", now));
    }

    private void poison(RagEmbeddingTask task, String message) {
        taskMapper.update(null, new UpdateWrapper<RagEmbeddingTask>()
                .eq("id", task.getId())
                .eq("status", STATUS_RUNNING)
                .eq("attempt_count", safeAttemptCount(task))
                .set("status", STATUS_POISONED)
                .set("last_error", clip(message))
                .set("next_retry_at", null)
                .set("updated_at", LocalDateTime.now()));
    }

    private String embeddingHash(RagChunk chunk, float[] vector) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, embeddingProvider.providerName());
            updateDigest(digest, embeddingProvider.modelName());
            updateDigest(digest, chunk.getContentHash());
            for (float value : vector) {
                updateDigest(digest, Float.toString(value));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is not available", error);
        }
    }

    private static void updateDigest(MessageDigest digest, String value) {
        digest.update((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0x1f);
    }

    private static int safeAttemptCount(RagEmbeddingTask task) {
        return task.getAttemptCount() == null ? 0 : task.getAttemptCount();
    }

    private static String clip(String message) {
        if (message == null || message.isBlank()) {
            return "unknown embedding error";
        }
        return message.length() <= 2000 ? message : message.substring(0, 2000);
    }

    public record RagEmbeddingBatchResult(
            int selectedTasks,
            int succeededTasks,
            int failedTasks,
            boolean enabled,
            boolean alreadyRunning
    ) {
    }
}
