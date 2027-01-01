package business

import (
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"testing"
)

func TestFeedbackOwnershipSurvivesRenameAndCannotBeInherited(t *testing.T) {
	db := mysqltest.Open(t, &reliability.RequestHistory{})
	svc := NewConsultationFeedbackService(db)
	if err := svc.EnsureTable(); err != nil {
		t.Fatal(err)
	}
	body := map[string]any{"content": "original account content"}
	first, created, err := svc.Create("reused-name", false, body, "identity-feedback", 1)
	if err != nil || !created {
		t.Fatalf("create: %v %v", created, err)
	}
	if _, created, err := svc.Create("renamed-original", false, body, "identity-feedback", 1); err != nil || created {
		t.Fatalf("rename replay: %v %v", created, err)
	}
	if _, _, err := svc.Create("reused-name", false, body, "identity-feedback", 2); err == nil {
		t.Fatal("replacement account replayed original key")
	}
	items, err := svc.List("renamed-original", false, 1)
	if err != nil || len(items) != 1 {
		t.Fatalf("original scope: %v %#v", err, items)
	}
	items, err = svc.List("reused-name", false, 2)
	if err != nil || len(items) != 0 {
		t.Fatalf("replacement inherited feedback: %v %#v", err, items)
	}
	id := first["feedbackId"].(int64)
	if _, err := svc.Update("reused-name", false, id, map[string]any{"content": "replacement"}, 2); err == nil {
		t.Fatal("replacement edited original feedback")
	}
	if _, err := svc.Update("renamed-original", false, id, map[string]any{"content": "original edit"}, 1); err != nil {
		t.Fatal(err)
	}
	if _, created, err := svc.Create("renamed-original", false, body, "", 1); err != nil || !created {
		t.Fatalf("no-key create: %v %v", created, err)
	}
	if _, created, err := svc.Create("reused-name", false, body, "legacy-unbound"); err != nil || !created {
		t.Fatalf("legacy fixture: %v %v", created, err)
	}
	items, err = svc.List("reused-name", false, 2)
	if err != nil || len(items) != 0 {
		t.Fatalf("unbound history exposed: %v %#v", err, items)
	}
	items, err = svc.List("renamed-original", false, 1)
	if err != nil || len(items) != 2 {
		t.Fatalf("no-key identity missing: %v %#v", err, items)
	}
	items, err = svc.List("staff", true, 3)
	if err != nil || len(items) != 3 {
		t.Fatalf("staff lost history: %v %#v", err, items)
	}
}
