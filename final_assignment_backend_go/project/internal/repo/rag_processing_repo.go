package repo

import (
	"context"
	"errors"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type RagProcessingRepo struct{ db *gorm.DB }

func NewRagProcessingRepo(db *gorm.DB) *RagProcessingRepo { return &RagProcessingRepo{db: db} }

func nextRagGeneration(tx *gorm.DB) (int64, error) {
	var counter domain.RagProcessingCounter
	if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&counter, 1).Error; err != nil {
		return 0, err
	}
	counter.Generation++
	return counter.Generation, tx.Model(&counter).Update("generation", counter.Generation).Error
}

func lockRagChunk(tx *gorm.DB, id string) (*domain.RagChunk, error) {
	var chunk domain.RagChunk
	err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ?", id).First(&chunk).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return &chunk, nil
}

func (r *RagProcessingRepo) ClaimTask(ctx context.Context, id, owner string, now time.Time, ttl time.Duration, maxAttempts int) (*domain.RagEmbeddingTask, error) {
	var snapshot domain.RagEmbeddingTask
	if err := r.db.WithContext(ctx).Where("id = ?", id).First(&snapshot).Error; err != nil {
		return nil, err
	}
	var task domain.RagEmbeddingTask
	unavailable := false
	err := r.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		chunk, err := lockRagChunk(tx, snapshot.ChunkID)
		if err != nil {
			return err
		}
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ?", id).First(&task).Error; err != nil {
			return err
		}
		eligible := task.Status == domain.RagEmbeddingTaskStatusPending || (task.Status == domain.RagEmbeddingTaskStatusFailed && (task.NextRetryAt == nil || !now.Before(*task.NextRetryAt))) || (task.Status == domain.RagEmbeddingTaskStatusRunning && (task.LeaseUntil == nil || !now.Before(*task.LeaseUntil)))
		if !eligible {
			return domain.ErrRagLeaseBusy
		}
		if task.AttemptCount >= maxAttempts {
			unavailable = true
			return tx.Model(&task).Updates(map[string]any{"status": domain.RagEmbeddingTaskStatusPoisoned, "lease_owner": "", "lease_until": nil, "last_error": "processing attempt limit exhausted", "updated_at": now}).Error
		}
		var active int64
		if err := tx.Model(&domain.RagEmbeddingTask{}).Where("chunk_id = ? AND id <> ? AND status = ? AND lease_until > ?", task.ChunkID, id, domain.RagEmbeddingTaskStatusRunning, now).Count(&active).Error; err != nil {
			return err
		}
		if active > 0 {
			return domain.ErrRagLeaseBusy
		}
		generation, err := nextRagGeneration(tx)
		if err != nil {
			return err
		}
		if chunk != nil {
			if err := tx.Model(chunk).Updates(map[string]any{"processing_generation": generation, "status": domain.RagChunkStatusPendingEmbedding, "updated_at": now}).Error; err != nil {
				return err
			}
		}
		until := now.Add(ttl)
		task.ProcessingGeneration = generation
		task.LeaseOwner = owner
		task.LeaseUntil = &until
		task.AttemptCount++
		task.Status = domain.RagEmbeddingTaskStatusRunning
		task.NextRetryAt = nil
		task.LastError = ""
		task.UpdatedAt = now
		return tx.Model(&task).Updates(map[string]any{"processing_generation": generation, "lease_owner": owner, "lease_until": until, "status": task.Status, "attempt_count": task.AttemptCount, "next_retry_at": nil, "last_error": "", "updated_at": now}).Error
	})
	if err != nil {
		return nil, err
	}
	if unavailable {
		return nil, domain.ErrRagLeaseBusy
	}
	return &task, nil
}

func (r *RagProcessingRepo) CurrentClaim(ctx context.Context, task domain.RagEmbeddingTask) (bool, error) {
	var count int64
	err := r.db.WithContext(ctx).Table("rag_embedding_task AS t").Joins("JOIN rag_chunk AS c ON c.id = t.chunk_id AND c.processing_generation = t.processing_generation").
		Where("t.id = ? AND t.lease_owner = ? AND t.processing_generation = ? AND t.status = ? AND t.lease_until > ?", task.ID, task.LeaseOwner, task.ProcessingGeneration, domain.RagEmbeddingTaskStatusRunning, time.Now().UTC()).Count(&count).Error
	return count == 1, err
}

// All operations lock chunk, then task, then the counter; they never reverse it.
func (r *RagProcessingRepo) SaveClaim(ctx context.Context, task *domain.RagEmbeddingTask, chunkUpdate *domain.RagChunk) error {
	return r.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		chunk, err := lockRagChunk(tx, task.ChunkID)
		if err != nil {
			return err
		}
		var current domain.RagEmbeddingTask
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ?", task.ID).First(&current).Error; err != nil {
			if errors.Is(err, gorm.ErrRecordNotFound) {
				return domain.ErrRagLeaseLost
			}
			return err
		}
		if current.Status != domain.RagEmbeddingTaskStatusRunning || current.LeaseOwner != task.LeaseOwner || current.ProcessingGeneration != task.ProcessingGeneration || current.LeaseUntil == nil || !time.Now().UTC().Before(*current.LeaseUntil) {
			return domain.ErrRagLeaseLost
		}
		if chunk != nil && chunk.ProcessingGeneration != task.ProcessingGeneration {
			return domain.ErrRagLeaseLost
		}
		if chunkUpdate != nil {
			if chunk == nil {
				return domain.ErrRagLeaseLost
			}
			result := tx.Model(chunk).Where("processing_generation = ?", task.ProcessingGeneration).Updates(map[string]any{"status": chunkUpdate.Status, "embedding_model": chunkUpdate.EmbeddingModel, "embedding_hash": chunkUpdate.EmbeddingHash, "updated_at": chunkUpdate.UpdatedAt})
			if result.Error != nil {
				return result.Error
			}
			if result.RowsAffected != 1 {
				return domain.ErrRagLeaseLost
			}
		}
		return tx.Model(&current).Updates(map[string]any{"status": task.Status, "provider": task.Provider, "model": task.Model, "last_error": task.LastError, "next_retry_at": task.NextRetryAt, "lease_owner": "", "lease_until": nil, "updated_at": task.UpdatedAt}).Error
	})
}

func (r *RagProcessingRepo) RequeueChunk(ctx context.Context, id, provider, model string, now time.Time) (int64, int64, error) {
	var chunks, tasks int64
	err := r.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		chunk, err := lockRagChunk(tx, id)
		if err != nil {
			return err
		}
		if chunk == nil {
			return nil
		}
		generation, err := nextRagGeneration(tx)
		if err != nil {
			return err
		}
		result := tx.Model(chunk).Updates(map[string]any{"processing_generation": generation, "status": domain.RagChunkStatusPendingEmbedding, "embedding_model": model, "embedding_hash": "", "updated_at": now})
		if result.Error != nil {
			return result.Error
		}
		chunks = result.RowsAffected
		result = tx.Model(&domain.RagEmbeddingTask{}).Where("chunk_id = ?", id).Updates(map[string]any{"processing_generation": generation, "provider": provider, "model": model, "status": domain.RagEmbeddingTaskStatusPending, "attempt_count": 0, "lease_owner": "", "lease_until": nil, "next_retry_at": nil, "last_error": "", "updated_at": now})
		tasks = result.RowsAffected
		return result.Error
	})
	return chunks, tasks, err
}
