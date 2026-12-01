package repo

import (
	"context"
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"gorm.io/gorm"
	"testing"
)

func TestChunkUpsertReportsGenerationChangedAfterRead(t *testing.T) {
	_, db := ragLeaseFixture(t)
	raw, err := db.DB()
	if err != nil {
		t.Fatal(err)
	}
	if err := db.Callback().Update().Before("gorm:update").Register("test:advance_generation", func(tx *gorm.DB) {
		if tx.Statement.Schema != nil && tx.Statement.Schema.Table == "rag_chunk" {
			_, err := raw.Exec("UPDATE rag_chunk SET processing_generation = 1 WHERE id = 'chunk'")
			if err != nil {
				tx.AddError(err)
			}
		}
	}); err != nil {
		t.Fatal(err)
	}
	err = NewRagChunkRepo(db).Save(context.Background(), &domain.RagChunk{ID: "chunk", ProcessingGeneration: 0, Content: "stale"})
	if !errors.Is(err, domain.ErrRagLeaseLost) {
		t.Fatalf("stale upsert reported success: %v", err)
	}
}
