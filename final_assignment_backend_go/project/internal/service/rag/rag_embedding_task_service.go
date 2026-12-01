package rag

import (
	"context"
	"errors"
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"github.com/google/uuid"
	"sync/atomic"
	"time"

	"final_assignment_backend_go/project/internal/domain"
)

type RagEmbeddingTaskService struct {
	tasks      RagEmbeddingTaskStore
	chunks     RagChunkStore
	documents  RagDocumentStore
	provider   RagEmbeddingProvider
	vectors    RagVectorStore
	config     RagConfig
	running    atomic.Bool
	processing RagProcessingStore
}

func NewRagEmbeddingTaskService(tasks RagEmbeddingTaskStore, chunks RagChunkStore, config RagConfig) *RagEmbeddingTaskService {
	return &RagEmbeddingTaskService{
		tasks:  tasks,
		chunks: chunks,
		config: normalizeRagConfig(config),
	}
}

func (s *RagEmbeddingTaskService) WithProcessing(documents RagDocumentStore, provider RagEmbeddingProvider, vectors RagVectorStore, processing RagProcessingStore) *RagEmbeddingTaskService {
	s.documents = documents
	s.provider = provider
	s.vectors = vectors
	s.processing = processing
	return s
}

func (s *RagEmbeddingTaskService) WithProcessingStore(processing RagProcessingStore) *RagEmbeddingTaskService {
	s.processing = processing
	return s
}

func (s *RagEmbeddingTaskService) EnsurePendingTask(ctx context.Context, chunk domain.RagChunk, now time.Time) (domain.RagEmbeddingTask, error) {
	provider := defaultIfBlank(s.config.EmbeddingProvider, "unassigned")
	model := defaultIfBlank(s.config.EmbeddingModel, "unassigned")
	key := stableRagID("emb", chunk.ID, provider, model)
	task, err := s.tasks.FindByID(ctx, key)
	if err == nil {
		return *task, nil
	}
	if !errors.Is(err, shared.ErrNotFound) {
		return domain.RagEmbeddingTask{}, err
	}
	task = &domain.RagEmbeddingTask{ID: key, ChunkID: chunk.ID, TaskKey: key, Provider: provider, Model: model, Status: domain.RagEmbeddingTaskStatusPending, CreatedAt: now, UpdatedAt: now}
	if err := s.tasks.Save(ctx, task); err != nil {
		return domain.RagEmbeddingTask{}, err
	}
	return *task, nil
}

func (s *RagEmbeddingTaskService) EnsurePendingTasks(ctx context.Context, chunks []domain.RagChunk, now time.Time) ([]domain.RagEmbeddingTask, error) {
	tasks := make([]domain.RagEmbeddingTask, 0, len(chunks))
	for _, chunk := range chunks {
		task, err := s.EnsurePendingTask(ctx, chunk, now)
		if err != nil {
			return nil, err
		}
		tasks = append(tasks, task)
	}
	return tasks, nil
}

func (s *RagEmbeddingTaskService) ProcessPendingBatch(ctx context.Context, limit int) (RagEmbeddingBatchResult, error) {
	if !s.config.Enabled || !s.config.EmbeddingEnabled {
		return RagEmbeddingBatchResult{Enabled: false}, nil
	}
	if !s.running.CompareAndSwap(false, true) {
		return RagEmbeddingBatchResult{Enabled: true, AlreadyRunning: true}, nil
	}
	defer s.running.Store(false)

	limit = normalizeLimit(limit, s.config.MaxBatchSize)
	tasks, err := s.tasks.ListRunnable(ctx, limit, time.Now())
	if err != nil {
		return RagEmbeddingBatchResult{}, err
	}
	if len(tasks) == 0 {
		return RagEmbeddingBatchResult{Enabled: true}, nil
	}
	if s.documents == nil || s.provider == nil || s.vectors == nil || s.processing == nil {
		return RagEmbeddingBatchResult{}, fmt.Errorf("rag embedding processor is not configured")
	}

	result := RagEmbeddingBatchResult{SelectedTasks: len(tasks), Enabled: true}
	for _, task := range tasks {
		if err := ctx.Err(); err != nil {
			return result, err
		}
		if err := s.processTask(ctx, task); err != nil {
			if errors.Is(err, domain.ErrRagLeaseBusy) || errors.Is(err, domain.ErrRagLeaseLost) {
				result.SkippedTasks++
			} else {
				result.FailedTasks++
			}
			continue
		}
		result.SucceededTasks++
	}
	return result, nil
}

func (s *RagEmbeddingTaskService) processTask(ctx context.Context, task domain.RagEmbeddingTask) error {
	now := time.Now().UTC()
	claimed, err := s.processing.ClaimTask(ctx, task.ID, uuid.NewString(), now, s.config.ProcessingLease, s.config.MaxEmbeddingAttempts)
	if err != nil {
		return err
	}
	task = *claimed
	task.Provider = s.provider.ProviderName()
	task.Model = s.provider.ModelName()
	workCtx, cancel := context.WithTimeout(ctx, s.config.ProcessingLease)
	defer cancel()
	chunk, err := s.chunks.FindByID(workCtx, task.ChunkID)
	if err != nil {
		if errors.Is(err, shared.ErrNotFound) {
			return s.poisonTask(ctx, task, "RAG chunk does not exist: "+task.ChunkID)
		}
		return s.failTask(ctx, task, err)
	}
	document, err := s.documents.FindByID(workCtx, chunk.DocumentID)
	if err != nil {
		if errors.Is(err, shared.ErrNotFound) {
			return s.poisonTask(ctx, task, "RAG document does not exist: "+chunk.DocumentID)
		}
		return s.failTask(ctx, task, err)
	}
	vector, err := s.provider.Embed(workCtx, chunk.Content)
	if err != nil {
		return s.failTask(ctx, task, err)
	}
	current, err := s.processing.CurrentClaim(workCtx, task)
	if err != nil {
		return s.failTask(ctx, task, err)
	}
	if !current {
		return domain.ErrRagLeaseLost
	}
	chunk.ProcessingGeneration = task.ProcessingGeneration
	if err := s.vectors.IndexChunk(workCtx, *document, *chunk, vector, task.Provider, task.Model); err != nil {
		return s.failTask(ctx, task, err)
	}
	chunk.Status = domain.RagChunkStatusEmbedded
	chunk.EmbeddingModel = task.Model
	chunk.EmbeddingHash = embeddingHash(*chunk, vector, task.Provider, task.Model)
	chunk.UpdatedAt = time.Now().UTC()
	task.Status = domain.RagEmbeddingTaskStatusSucceeded
	task.LastError = ""
	task.NextRetryAt = nil
	task.UpdatedAt = chunk.UpdatedAt
	if err := s.processing.SaveClaim(ctx, &task, chunk); err != nil {
		return s.failTask(ctx, task, err)
	}
	return nil
}

func (s *RagEmbeddingTaskService) failTask(ctx context.Context, task domain.RagEmbeddingTask, failure error) error {
	now := time.Now().UTC()
	if task.AttemptCount >= s.config.MaxEmbeddingAttempts {
		task.Status = domain.RagEmbeddingTaskStatusPoisoned
		task.NextRetryAt = nil
	} else {
		nextRetry := now.Add(s.config.RetryDelay)
		task.Status = domain.RagEmbeddingTaskStatusFailed
		task.NextRetryAt = &nextRetry
	}
	task.LastError = clipString(failure.Error(), 2000)
	task.UpdatedAt = now
	if err := s.processing.SaveClaim(ctx, &task, nil); err != nil {
		return errors.Join(err, errors.New(task.LastError))
	}
	return failure
}

func (s *RagEmbeddingTaskService) poisonTask(ctx context.Context, task domain.RagEmbeddingTask, message string) error {
	now := time.Now().UTC()
	task.Status = domain.RagEmbeddingTaskStatusPoisoned
	task.LastError = clipString(message, 2000)
	task.NextRetryAt = nil
	task.UpdatedAt = now
	if err := s.processing.SaveClaim(ctx, &task, nil); err != nil {
		return errors.Join(err, errors.New(task.LastError))
	}
	return fmt.Errorf("%s", message)
}

func (s *RagEmbeddingTaskService) RequeueChunk(ctx context.Context, chunkID string, now time.Time) (RagRequeueResult, error) {
	if s.processing == nil {
		return RagRequeueResult{}, fmt.Errorf("RAG processing store is not configured")
	}
	provider := defaultIfBlank(s.config.EmbeddingProvider, "unassigned")
	model := defaultIfBlank(s.config.EmbeddingModel, "unassigned")
	chunks, tasks, err := s.processing.RequeueChunk(ctx, chunkID, provider, model, now)
	if err != nil {
		return RagRequeueResult{}, err
	}
	result := RagRequeueResult{RequeuedChunks: int(chunks), RequeuedTasks: int(tasks)}
	if chunks == 0 || tasks > 0 {
		return result, nil
	}
	chunk, err := s.chunks.FindByID(ctx, chunkID)
	if err != nil {
		return RagRequeueResult{}, err
	}
	if _, err := s.EnsurePendingTask(ctx, *chunk, now); err != nil {
		return RagRequeueResult{}, err
	}
	result.CreatedTasks = 1
	return result, nil
}

func (s *RagEmbeddingTaskService) RequeueChunks(ctx context.Context, limit int, now time.Time) (RagRequeueResult, error) {
	chunks, err := s.chunks.ListForRequeue(ctx, normalizeLimit(limit, s.config.MaxRequeueLimit))
	if err != nil {
		return RagRequeueResult{}, err
	}

	var result RagRequeueResult
	for _, chunk := range chunks {
		chunkResult, err := s.RequeueChunk(ctx, chunk.ID, now)
		if err != nil {
			return RagRequeueResult{}, err
		}
		result.RequeuedChunks += chunkResult.RequeuedChunks
		result.RequeuedTasks += chunkResult.RequeuedTasks
		result.CreatedTasks += chunkResult.CreatedTasks
	}
	return result, nil
}
