package repo

import (
	"context"
	"errors"
	"sync"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
)

func ragLeaseFixture(t *testing.T) (*RagProcessingRepo, *gorm.DB) {
	t.Helper()
	db := mysqltest.Open(t, &domain.RagChunk{}, &domain.RagEmbeddingTask{}, &domain.RagProcessingCounter{})
	if err := db.Create(&domain.RagProcessingCounter{ID: 1}).Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Create(&domain.RagChunk{ID: "chunk", DocumentID: "doc", Content: "synthetic", Status: domain.RagChunkStatusPendingEmbedding}).Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Create(&domain.RagEmbeddingTask{ID: "task", ChunkID: "chunk", Status: domain.RagEmbeddingTaskStatusPending}).Error; err != nil {
		t.Fatal(err)
	}
	return NewRagProcessingRepo(db), db
}

func TestRagClaimHasSingleDatabaseWinner(t *testing.T) {
	store, _ := ragLeaseFixture(t)
	start := make(chan struct{})
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i := range errs {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			<-start
			_, errs[i] = store.ClaimTask(context.Background(), "task", string(rune('a'+i)), time.Now().UTC(), time.Minute, 3)
		}(i)
	}
	close(start)
	wg.Wait()
	winners := 0
	for _, err := range errs {
		if err == nil {
			winners++
		} else if !errors.Is(err, domain.ErrRagLeaseBusy) {
			t.Fatal(err)
		}
	}
	if winners != 1 {
		t.Fatalf("claim winners=%d errors=%v", winners, errs)
	}
}

func TestRagExpiredLeaseRecoversAcrossStoreRestart(t *testing.T) {
	store, db := ragLeaseFixture(t)
	ctx := context.Background()
	old, err := store.ClaimTask(ctx, "task", "old", time.Now().UTC().Add(-2*time.Minute), time.Minute, 3)
	if err != nil {
		t.Fatal(err)
	}
	runnable, err := NewRagEmbeddingTaskRepo(db).ListRunnable(ctx, 10, time.Now().UTC())
	if err != nil || len(runnable) != 1 {
		t.Fatalf("expired lease runnable=%d err=%v", len(runnable), err)
	}
	next, err := NewRagProcessingRepo(db).ClaimTask(ctx, "task", "new", time.Now().UTC(), time.Minute, 3)
	if err != nil {
		t.Fatal(err)
	}
	if next.ProcessingGeneration <= old.ProcessingGeneration {
		t.Fatal("restart reused old generation")
	}
	old.Status = domain.RagEmbeddingTaskStatusSucceeded
	old.UpdatedAt = time.Now().UTC()
	if err := store.SaveClaim(ctx, old, nil); !errors.Is(err, domain.ErrRagLeaseLost) {
		t.Fatalf("old terminal=%v", err)
	}
	current, err := store.CurrentClaim(ctx, *next)
	if err != nil || !current {
		t.Fatalf("replacement current=%v err=%v", current, err)
	}
}

func TestRagRequeueInvalidatesOldLease(t *testing.T) {
	store, _ := ragLeaseFixture(t)
	ctx := context.Background()
	old, err := store.ClaimTask(ctx, "task", "old", time.Now().UTC(), time.Minute, 3)
	if err != nil {
		t.Fatal(err)
	}
	if _, _, err := store.RequeueChunk(ctx, "chunk", "deterministic", "test", time.Now().UTC()); err != nil {
		t.Fatal(err)
	}
	current, err := store.CurrentClaim(ctx, *old)
	if err != nil || current {
		t.Fatalf("requeue kept old lease current=%v err=%v", current, err)
	}
	old.Status = domain.RagEmbeddingTaskStatusFailed
	old.UpdatedAt = time.Now().UTC()
	if err := store.SaveClaim(ctx, old, nil); !errors.Is(err, domain.ErrRagLeaseLost) {
		t.Fatalf("late failure=%v", err)
	}
}

func TestRagDeletionEpochPrecedesRecreatedChunkEpoch(t *testing.T) {
	db := mysqltest.Open(t, &domain.RagDocument{}, &domain.RagChunk{}, &domain.RagEmbeddingTask{}, &domain.RagProcessingCounter{})
	if err := db.Create(&domain.RagProcessingCounter{ID: 1}).Error; err != nil {
		t.Fatal(err)
	}
	create := func() {
		t.Helper()
		if err := db.Create(&domain.RagDocument{ID: "doc"}).Error; err != nil {
			t.Fatal(err)
		}
		if err := db.Create(&domain.RagChunk{ID: "chunk", DocumentID: "doc"}).Error; err != nil {
			t.Fatal(err)
		}
		if err := db.Create(&domain.RagEmbeddingTask{ID: "task", ChunkID: "chunk", Status: domain.RagEmbeddingTaskStatusPending}).Error; err != nil {
			t.Fatal(err)
		}
	}
	create()
	store := NewRagProcessingRepo(db)
	ctx := context.Background()
	old, err := store.ClaimTask(ctx, "task", "old", time.Now().UTC(), time.Minute, 3)
	if err != nil {
		t.Fatal(err)
	}
	deleted, _, err := NewRagTreeDeletionRepo(db).DeleteDocumentTree(ctx, "doc")
	if err != nil {
		t.Fatal(err)
	}
	if len(deleted) != 1 || deleted[0].Generation <= old.ProcessingGeneration {
		t.Fatalf("deletion epoch=%v old=%d", deleted, old.ProcessingGeneration)
	}
	create()
	next, err := store.ClaimTask(ctx, "task", "new", time.Now().UTC(), time.Minute, 3)
	if err != nil {
		t.Fatal(err)
	}
	if next.ProcessingGeneration <= deleted[0].Generation {
		t.Fatal("recreated chunk reused deletion epoch")
	}
}
