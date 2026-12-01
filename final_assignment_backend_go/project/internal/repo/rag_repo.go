package repo

import (
	"context"
	"errors"
	"time"

	"final_assignment_backend_go/project/internal/domain"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type RagDocumentRepo struct {
	db *gorm.DB
}

func NewRagDocumentRepo(db *gorm.DB) *RagDocumentRepo {
	return &RagDocumentRepo{db: db}
}

func (r *RagDocumentRepo) Save(ctx context.Context, document *domain.RagDocument) error {
	return r.db.WithContext(ctx).Save(document).Error
}

func (r *RagDocumentRepo) FindByID(ctx context.Context, id string) (*domain.RagDocument, error) {
	var document domain.RagDocument
	err := r.db.WithContext(ctx).Where("id = ?", id).First(&document).Error
	if err != nil {
		return nil, err
	}
	return &document, nil
}

func (r *RagDocumentRepo) List(ctx context.Context, query string, limit int) ([]domain.RagDocument, error) {
	var documents []domain.RagDocument
	err := applyRagDocumentQuery(r.db.WithContext(ctx), query).
		Order("updated_at DESC").
		Limit(limit).
		Find(&documents).Error
	return documents, err
}

func (r *RagDocumentRepo) ListPage(ctx context.Context, query string, offset, limit int) ([]domain.RagDocument, int64, error) {
	db := applyRagDocumentQuery(r.db.WithContext(ctx), query)
	var total int64
	if err := db.Model(&domain.RagDocument{}).Count(&total).Error; err != nil {
		return nil, 0, err
	}
	var documents []domain.RagDocument
	err := db.Order("updated_at DESC").Offset(offset).Limit(limit).Find(&documents).Error
	return documents, total, err
}

func applyRagDocumentQuery(db *gorm.DB, query string) *gorm.DB {
	if query == "" {
		return db
	}
	like := "%" + query + "%"
	return db.Where(
		"title LIKE ? OR source_table LIKE ? OR source_id LIKE ? OR acl_scope LIKE ? OR route LIKE ? OR metadata_json LIKE ?",
		like, like, like, like, like, like,
	)
}

func (r *RagDocumentRepo) Count(ctx context.Context) (int64, error) {
	var count int64
	err := r.db.WithContext(ctx).Model(&domain.RagDocument{}).Count(&count).Error
	return count, err
}

func (r *RagDocumentRepo) CountByStatus(ctx context.Context, status string) (int64, error) {
	var count int64
	err := r.db.WithContext(ctx).Model(&domain.RagDocument{}).Where("status = ?", status).Count(&count).Error
	return count, err
}

type RagChunkRepo struct {
	db *gorm.DB
}

func NewRagChunkRepo(db *gorm.DB) *RagChunkRepo {
	return &RagChunkRepo{db: db}
}

func (r *RagChunkRepo) Save(ctx context.Context, chunk *domain.RagChunk) error {
	var existing domain.RagChunk
	db := r.db.WithContext(ctx)
	if err := db.Where("id = ?", chunk.ID).First(&existing).Error; errors.Is(err, gorm.ErrRecordNotFound) {
		return db.Clauses(clause.OnConflict{DoNothing: true}).Create(chunk).Error
	} else if err != nil {
		return err
	}
	result := db.Model(&domain.RagChunk{}).Where("id = ? AND processing_generation = ?", chunk.ID, chunk.ProcessingGeneration).Updates(map[string]any{"content": chunk.Content, "content_hash": chunk.ContentHash, "token_count": chunk.TokenCount, "char_count": chunk.CharCount, "source_field": chunk.SourceField, "updated_at": chunk.UpdatedAt})
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected == 0 {
		var current domain.RagChunk
		if err := db.Where("id = ?", chunk.ID).First(&current).Error; errors.Is(err, gorm.ErrRecordNotFound) {
			return domain.ErrRagLeaseLost
		} else if err != nil {
			return err
		}
		if current.ProcessingGeneration != chunk.ProcessingGeneration {
			return domain.ErrRagLeaseLost
		}
	}
	return nil
}

func (r *RagChunkRepo) FindByID(ctx context.Context, id string) (*domain.RagChunk, error) {
	var chunk domain.RagChunk
	err := r.db.WithContext(ctx).Where("id = ?", id).First(&chunk).Error
	if err != nil {
		return nil, err
	}
	return &chunk, nil
}

func (r *RagChunkRepo) ListByDocumentID(ctx context.Context, documentID string) ([]domain.RagChunk, error) {
	var chunks []domain.RagChunk
	err := r.db.WithContext(ctx).Where("document_id = ?", documentID).Order("chunk_no ASC").Find(&chunks).Error
	return chunks, err
}

func (r *RagChunkRepo) ListForRequeue(ctx context.Context, limit int) ([]domain.RagChunk, error) {
	var chunks []domain.RagChunk
	err := r.db.WithContext(ctx).Order("updated_at ASC").Limit(limit).Find(&chunks).Error
	return chunks, err
}

func (r *RagChunkRepo) Count(ctx context.Context) (int64, error) {
	var count int64
	err := r.db.WithContext(ctx).Model(&domain.RagChunk{}).Count(&count).Error
	return count, err
}

type RagEmbeddingTaskRepo struct {
	db *gorm.DB
}

func NewRagEmbeddingTaskRepo(db *gorm.DB) *RagEmbeddingTaskRepo {
	return &RagEmbeddingTaskRepo{db: db}
}

func (r *RagEmbeddingTaskRepo) Save(ctx context.Context, task *domain.RagEmbeddingTask) error {
	db := r.db.WithContext(ctx)
	if err := db.Clauses(clause.OnConflict{DoNothing: true}).Create(task).Error; err != nil {
		return err
	}
	return db.Where("id = ?", task.ID).First(task).Error
}

func (r *RagEmbeddingTaskRepo) FindByID(ctx context.Context, id string) (*domain.RagEmbeddingTask, error) {
	var task domain.RagEmbeddingTask
	err := r.db.WithContext(ctx).Where("id = ?", id).First(&task).Error
	if err != nil {
		return nil, err
	}
	return &task, nil
}

func (r *RagEmbeddingTaskRepo) ListRunnable(ctx context.Context, limit int, now time.Time) ([]domain.RagEmbeddingTask, error) {
	var tasks []domain.RagEmbeddingTask
	err := r.db.WithContext(ctx).
		Where("(status IN ? AND (next_retry_at IS NULL OR next_retry_at <= ?)) OR (status = ? AND (lease_until IS NULL OR lease_until <= ?))", []string{domain.RagEmbeddingTaskStatusPending, domain.RagEmbeddingTaskStatusFailed}, now, domain.RagEmbeddingTaskStatusRunning, now).
		Order("created_at ASC").
		Limit(limit).
		Find(&tasks).Error
	return tasks, err
}

func (r *RagEmbeddingTaskRepo) CountByStatus(ctx context.Context, status string) (int64, error) {
	var count int64
	err := r.db.WithContext(ctx).Model(&domain.RagEmbeddingTask{}).Where("status = ?", status).Count(&count).Error
	return count, err
}

func (r *RagEmbeddingTaskRepo) ListByChunkIDs(ctx context.Context, chunkIDs []string) ([]domain.RagEmbeddingTask, error) {
	if len(chunkIDs) == 0 {
		return []domain.RagEmbeddingTask{}, nil
	}
	var tasks []domain.RagEmbeddingTask
	err := r.db.WithContext(ctx).Where("chunk_id IN ?", chunkIDs).Find(&tasks).Error
	return tasks, err
}
