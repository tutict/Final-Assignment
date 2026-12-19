package finalassignmentbackend.rag.embedding;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import finalassignmentbackend.mapper.RagChunkMapper;
import finalassignmentbackend.mapper.RagDocumentMapper;
import finalassignmentbackend.mapper.RagEmbeddingTaskMapper;
import finalassignmentbackend.rag.entity.RagChunk;
import finalassignmentbackend.rag.entity.RagDocument;
import finalassignmentbackend.rag.entity.RagEmbeddingTask;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 嵌入队列的 MySQL 实现。
 *
 * <p>认领任务使用带状态条件的 UPDATE：只有把状态从 PENDING/FAILED 改成 RUNNING 成功的那一方
 * 才真正获得这个任务，多个后端同时轮询同一张表时不会重复处理同一条任务。
 */
@ApplicationScoped
public class MyBatisRagEmbeddingTaskStore implements RagEmbeddingTaskStore {

    @Inject RagEmbeddingTaskMapper taskMapper;
    @Inject RagChunkMapper chunkMapper;
    @Inject RagDocumentMapper documentMapper;
    @Inject RagProcessingStore processing;
    @Inject finalassignmentbackend.rag.config.RagProperties properties;

    @Override
    public List<RagEmbeddingTask> selectPending(int limit) {
        return taskMapper.selectList(new QueryWrapper<RagEmbeddingTask>()
                .in("status", List.of(RagEmbeddingStatus.PENDING, RagEmbeddingStatus.FAILED))
                .apply("(next_retry_at IS NULL OR next_retry_at <= CURRENT_TIMESTAMP(3))")
                .orderByAsc("created_at")
                .last("LIMIT " + limit));
    }

    @Override
    public boolean claim(RagEmbeddingTask task, String provider, String model) {
        return processing.claim(task, provider, model, properties.getEmbeddingMaxAttempts(),
                Math.max(120_000L, properties.getEmbeddingTimeout().plus(properties.getElasticsearchTimeout()).plusSeconds(30).toMillis()));
    }

    @Override
    public RagEmbeddingTask reload(String taskId) {
        return taskId == null ? null : taskMapper.selectById(taskId);
    }

    @Override
    public int reclaimStaleRunning(Duration staleAfter) {
        return processing.reclaimExpired();
    }

    @Override
    public RagChunk findChunk(String chunkId) {
        return chunkId == null ? null : chunkMapper.selectById(chunkId);
    }

    @Override
    public RagDocument findDocument(String documentId) {
        return documentId == null ? null : documentMapper.selectById(documentId);
    }

    @Override
    @Transactional
    public void markSucceeded(RagChunk chunk, RagEmbeddingTask task, String model, String embeddingHash) {
        processing.succeed(chunk, task, model, embeddingHash);
    }

    @Override
    public void markFailed(RagEmbeddingTask task, String message, int maxAttempts, Duration retryDelay) {
        processing.fail(task, message, maxAttempts, retryDelay, false);
    }

    @Override
    public void poison(RagEmbeddingTask task, String message) {
        processing.fail(task, message, 1, Duration.ZERO, true);
    }

    @Override
    public List<RagChunk> selectChunksNeedingEmbedding(int limit) {
        Set<String> chunkIds = new LinkedHashSet<>();
        List<RagChunk> chunks = new ArrayList<>(chunkMapper.selectList(new QueryWrapper<RagChunk>()
                .ne("status", RagEmbeddingStatus.CHUNK_EMBEDDED)
                .orderByAsc("updated_at")
                .last("LIMIT " + limit)));
        for (RagChunk chunk : chunks) {
            chunkIds.add(chunk.getId());
        }
        if (chunkIds.size() < limit) {
            List<RagEmbeddingTask> broken = taskMapper.selectList(new QueryWrapper<RagEmbeddingTask>()
                    .in("status", List.of(RagEmbeddingStatus.FAILED, RagEmbeddingStatus.POISONED)).orderByAsc("id").last("LIMIT " + limit));
            for (RagEmbeddingTask task : broken) {
                if(chunkIds.size()>=limit)break;
                if (task.getChunkId() == null || chunkIds.contains(task.getChunkId())) {
                    continue;
                }
                RagChunk chunk = chunkMapper.selectById(task.getChunkId());
                if (chunk != null) {
                    chunkIds.add(chunk.getId());
                    chunks.add(chunk);
                }
            }
        }
        return chunks;
    }

    @Override
    public List<RagChunk> selectChunks(int limit) {
        return chunkMapper.selectList(new QueryWrapper<RagChunk>()
                .orderByAsc("updated_at")
                .last("LIMIT " + limit));
    }

    @Override
    public RagProcessingStore.QueueCounts requeueChunk(RagChunk chunk, String provider, String model) {
        return processing.requeueDetailed(chunk.getId(), provider, model);
    }

    @Override public String maxChunkId() {
        RagChunk last=chunkMapper.selectOne(new QueryWrapper<RagChunk>().orderByDesc("id").last("LIMIT 1"));
        return last==null?null:last.getId();
    }
    @Override public List<RagChunk> selectChunksPage(String afterId,String throughId,int limit) {
        return chunkMapper.selectList(new QueryWrapper<RagChunk>().gt(afterId!=null,"id",afterId)
                .le("id",throughId).orderByAsc("id").last("LIMIT "+limit));
    }

    @Override
    public boolean currentClaim(RagEmbeddingTask claim) {
        return processing.current(claim);
    }

    private static String clip(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
