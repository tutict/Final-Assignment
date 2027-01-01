package business

import (
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"strings"
	"testing"
)

func TestFeedbackReplayChecksOriginalPayloadAfterEdit(t *testing.T) {
	db := mysqltest.Open(t, &reliability.RequestHistory{})
	svc := NewConsultationFeedbackService(db)
	if err := svc.EnsureTable(); err != nil {
		t.Fatal(err)
	}
	original := map[string]any{"content": "original", "contact": "test@example.com"}
	row, created, err := svc.Create("QA", false, original, "feedback-original")
	if err != nil || !created {
		t.Fatalf("create=%v %v", created, err)
	}
	if _, _, err := svc.Create("QA", false, map[string]any{"content": "different"}, "feedback-original"); err == nil {
		t.Fatal("same-user changed payload was replayed")
	}
	id := row["feedbackId"].(int64)
	if _, err := svc.Update("QA", false, id, map[string]any{"content": "edited"}); err != nil {
		t.Fatal(err)
	}
	if _, created, err := svc.Create("QA", false, original, "feedback-original"); err != nil || created {
		t.Fatalf("original request after edit=%v %v", created, err)
	}
}

func TestFeedback128CharacterKeyFitsRealLedger(t *testing.T) {
	db := mysqltest.Open(t, &reliability.RequestHistory{})
	if err := db.Exec("ALTER TABLE sys_request_history MODIFY idempotency_key VARCHAR(64) NOT NULL").Error; err != nil {
		t.Fatal(err)
	}
	svc := NewConsultationFeedbackService(db)
	if err := svc.EnsureTable(); err != nil {
		t.Fatal(err)
	}
	key := strings.Repeat("k", 128)
	body := map[string]any{"content": "long key"}
	row, created, err := svc.Create("QA", false, body, key)
	if err != nil || !created {
		t.Fatalf("128 key create=%v %v", created, err)
	}
	if _, err := svc.Update("QA", false, row["feedbackId"].(int64), map[string]any{"content": "edited"}); err != nil {
		t.Fatal(err)
	}
	if _, created, err := svc.Create("QA", false, body, key); err != nil || created {
		t.Fatalf("128 key replay=%v %v", created, err)
	}
}
