package rag

import (
	"context"
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/service/shared"
	"sync"
	"time"
)

type memoryRagProcessingStore struct {
	mu         sync.Mutex
	tasks      RagEmbeddingTaskStore
	chunks     RagChunkStore
	generation int64
}

func newMemoryRagProcessingStore(tasks RagEmbeddingTaskStore, chunks RagChunkStore) *memoryRagProcessingStore {
	return &memoryRagProcessingStore{tasks: tasks, chunks: chunks}
}
func (s *memoryRagProcessingStore) ClaimTask(ctx context.Context, id, owner string, now time.Time, ttl time.Duration, max int) (*domain.RagEmbeddingTask, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	task, err := s.tasks.FindByID(ctx, id)
	if err != nil {
		return nil, err
	}
	if task.Status == domain.RagEmbeddingTaskStatusSucceeded || task.Status == domain.RagEmbeddingTaskStatusPoisoned || (task.Status == domain.RagEmbeddingTaskStatusRunning && task.LeaseUntil != nil && now.Before(*task.LeaseUntil)) || (task.NextRetryAt != nil && now.Before(*task.NextRetryAt)) {
		return nil, domain.ErrRagLeaseBusy
	}
	if task.AttemptCount >= max {
		task.Status = domain.RagEmbeddingTaskStatusPoisoned
		task.LeaseOwner = ""
		task.LeaseUntil = nil
		_ = s.tasks.Save(ctx, task)
		return nil, domain.ErrRagLeaseBusy
	}
	chunk, err := s.chunks.FindByID(ctx, task.ChunkID)
	if err != nil && !errors.Is(err, shared.ErrNotFound) {
		return nil, err
	}
	if task.ProcessingGeneration > s.generation {
		s.generation = task.ProcessingGeneration
	}
	if chunk != nil && chunk.ProcessingGeneration > s.generation {
		s.generation = chunk.ProcessingGeneration
	}
	s.generation++
	if chunk != nil {
		chunk.ProcessingGeneration = s.generation
		chunk.Status = domain.RagChunkStatusPendingEmbedding
		if err := s.chunks.Save(ctx, chunk); err != nil {
			return nil, err
		}
	}
	until := now.Add(ttl)
	task.ProcessingGeneration = s.generation
	task.LeaseOwner = owner
	task.LeaseUntil = &until
	task.Status = domain.RagEmbeddingTaskStatusRunning
	task.AttemptCount++
	task.NextRetryAt = nil
	if err := s.tasks.Save(ctx, task); err != nil {
		return nil, err
	}
	return task, nil
}

func (s *memoryRagProcessingStore) CurrentClaim(ctx context.Context, task domain.RagEmbeddingTask) (bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, err := s.tasks.FindByID(ctx, task.ID)
	if err != nil {
		return false, err
	}
	chunk, err := s.chunks.FindByID(ctx, task.ChunkID)
	if err != nil {
		return false, err
	}
	return current.Status == domain.RagEmbeddingTaskStatusRunning && current.LeaseOwner == task.LeaseOwner && current.ProcessingGeneration == task.ProcessingGeneration && current.LeaseUntil != nil && time.Now().Before(*current.LeaseUntil) && chunk.ProcessingGeneration == task.ProcessingGeneration, nil
}

func (s *memoryRagProcessingStore) SaveClaim(ctx context.Context, task *domain.RagEmbeddingTask, chunk *domain.RagChunk) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	current, err := s.tasks.FindByID(ctx, task.ID)
	if err != nil {
		return err
	}
	if current.Status != domain.RagEmbeddingTaskStatusRunning || current.LeaseOwner != task.LeaseOwner || current.ProcessingGeneration != task.ProcessingGeneration || current.LeaseUntil == nil || !time.Now().Before(*current.LeaseUntil) {
		return domain.ErrRagLeaseLost
	}
	oldChunk, err := s.chunks.FindByID(ctx, task.ChunkID)
	if err != nil && !errors.Is(err, shared.ErrNotFound) {
		return err
	}
	if oldChunk != nil && oldChunk.ProcessingGeneration != task.ProcessingGeneration {
		return domain.ErrRagLeaseLost
	}
	if chunk != nil {
		if err := s.chunks.Save(ctx, chunk); err != nil {
			return err
		}
	}
	copy := *task
	copy.LeaseOwner = ""
	copy.LeaseUntil = nil
	if err := s.tasks.Save(ctx, &copy); err != nil {
		if oldChunk != nil {
			_ = s.chunks.Save(ctx, oldChunk)
		}
		return err
	}
	return nil
}

func (s *memoryRagProcessingStore) RequeueChunk(ctx context.Context, id, provider, model string, now time.Time) (int64, int64, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	chunk, err := s.chunks.FindByID(ctx, id)
	if errors.Is(err, shared.ErrNotFound) {
		return 0, 0, nil
	}
	if err != nil {
		return 0, 0, err
	}
	if chunk.ProcessingGeneration > s.generation {
		s.generation = chunk.ProcessingGeneration
	}
	s.generation++
	chunk.ProcessingGeneration = s.generation
	chunk.Status = domain.RagChunkStatusPendingEmbedding
	chunk.EmbeddingModel = model
	chunk.EmbeddingHash = ""
	if err := s.chunks.Save(ctx, chunk); err != nil {
		return 0, 0, err
	}
	tasks, err := s.tasks.ListByChunkIDs(ctx, []string{id})
	if err != nil {
		return 0, 0, err
	}
	for _, task := range tasks {
		task.Status = domain.RagEmbeddingTaskStatusPending
		task.ProcessingGeneration = s.generation
		task.LeaseOwner = ""
		task.LeaseUntil = nil
		task.AttemptCount = 0
		task.NextRetryAt = nil
		task.Provider = provider
		task.Model = model
		if err := s.tasks.Save(ctx, &task); err != nil {
			return 0, 0, err
		}
	}
	return 1, int64(len(tasks)), nil
}
