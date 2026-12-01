package rag

import (
	"context"
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"testing"
	"time"
)

type auditChunkStore struct {
	RagChunkStore
	readErr, saveErr error
}

func (s auditChunkStore) FindByID(ctx context.Context, id string) (*domain.RagChunk, error) {
	if s.readErr != nil {
		return nil, s.readErr
	}
	return s.RagChunkStore.FindByID(ctx, id)
}
func (s auditChunkStore) Save(ctx context.Context, chunk *domain.RagChunk) error {
	if s.saveErr != nil && chunk.Status == domain.RagChunkStatusEmbedded {
		return s.saveErr
	}
	return s.RagChunkStore.Save(ctx, chunk)
}

func TestAuditRagTransientReadFailureRemainsRetryable(t *testing.T) {
	tasks := newMemoryRagEmbeddingTaskStore()
	tasks.items["task"] = domain.RagEmbeddingTask{ID: "task", ChunkID: "chunk", Status: domain.RagEmbeddingTaskStatusPending}
	chunks := auditChunkStore{RagChunkStore: newMemoryRagChunkStore(), readErr: errors.New("synthetic database timeout")}
	svc := NewRagEmbeddingTaskService(tasks, chunks, DefaultRagConfig()).WithProcessing(newMemoryRagDocumentStore(), &memoryRagEmbeddingProvider{}, &memoryRagVectorStore{}, newMemoryRagProcessingStore(tasks, chunks))
	_, err := svc.ProcessPendingBatch(context.Background(), 1)
	if err != nil {
		t.Fatal(err)
	}
	if got := tasks.items["task"].Status; got != domain.RagEmbeddingTaskStatusFailed && got != domain.RagEmbeddingTaskStatusPending {
		t.Errorf("transient read failure became non-retryable: status=%s", got)
	}
}

func TestAuditRagPostIndexSaveFailureCanRecover(t *testing.T) {
	ctx := context.Background()
	tasks := newMemoryRagEmbeddingTaskStore()
	tasks.items["task"] = domain.RagEmbeddingTask{ID: "task", ChunkID: "chunk", Status: domain.RagEmbeddingTaskStatusPending}
	base := newMemoryRagChunkStore()
	base.items["chunk"] = domain.RagChunk{ID: "chunk", DocumentID: "doc", Content: "synthetic"}
	docs := newMemoryRagDocumentStore()
	docs.items["doc"] = domain.RagDocument{ID: "doc"}
	chunks := auditChunkStore{RagChunkStore: base, saveErr: errors.New("synthetic save timeout")}
	svc := NewRagEmbeddingTaskService(tasks, chunks, DefaultRagConfig()).WithProcessing(docs, &memoryRagEmbeddingProvider{}, &memoryRagVectorStore{}, newMemoryRagProcessingStore(tasks, chunks))
	result, err := svc.ProcessPendingBatch(ctx, 1)
	if err != nil {
		t.Fatal(err)
	}
	runnable, err := tasks.ListRunnable(ctx, 10, time.Now().Add(time.Hour))
	if err != nil {
		t.Fatal(err)
	}
	if result.FailedTasks != 1 || len(runnable) != 1 {
		t.Errorf("post-index save failure stranded task: status=%s failed=%d runnable=%d", tasks.items["task"].Status, result.FailedTasks, len(runnable))
	}
}
