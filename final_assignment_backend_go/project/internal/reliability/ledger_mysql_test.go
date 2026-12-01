package reliability

import (
	"errors"
	"fmt"
	"sync"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
)

func openTraffic(t *testing.T) *gorm.DB {
	t.Helper()
	db := mysqltest.Open(t, &RequestHistory{})
	if err := db.Exec("CREATE UNIQUE INDEX test_idempotency_key ON sys_request_history(idempotency_key(191))").Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Exec("CREATE TABLE payment_record (payment_id BIGINT PRIMARY KEY)").Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Exec("INSERT INTO payment_record(payment_id) VALUES (4)").Error; err != nil {
		t.Fatal(err)
	}
	return db
}

func TestAcquireReplayConflictAndFailedRetry(t *testing.T) {
	db := openTraffic(t)
	fp := Fingerprint("same")
	c, err := Acquire(db, "replay", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := Acquire(db, "replay", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil); !errors.Is(err, ErrInProgress) {
		t.Fatalf("busy=%v", err)
	}
	if err := Complete(db, c, 4); err != nil {
		t.Fatal(err)
	}
	if _, err := Acquire(db, "replay", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil); !errors.Is(err, ErrReplay) {
		t.Fatalf("replay=%v", err)
	}
	if _, err := Acquire(db, "replay", "PAYMENT_CREATE", "POST", "/api/payments", Fingerprint("other"), nil); !errors.Is(err, ErrConflict) {
		t.Fatalf("conflict=%v", err)
	}
	failed, err := Acquire(db, "failed", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
	if err != nil {
		t.Fatal(err)
	}
	if err := Fail(db, failed, errors.New("failure")); err != nil {
		t.Fatal(err)
	}
	if _, err := Acquire(db, "failed", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil); err != nil {
		t.Fatalf("retry=%v", err)
	}
}

func TestConcurrentReserveSingleWinner(t *testing.T) {
	db := openTraffic(t)
	key := fmt.Sprintf("reliability-concurrent-%d", time.Now().UnixNano())
	t.Cleanup(func() {
		db.Where("idempotency_key = ?", key).Delete(&RequestHistory{})
	})
	fp := Fingerprint("same")
	var wg sync.WaitGroup
	errs := make([]error, 2)
	for i := 0; i < 2; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			_, errs[i] = Acquire(db, key, "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
		}(i)
	}
	wg.Wait()
	wins := 0
	for _, err := range errs {
		if err == nil {
			wins++
		}
	}
	if wins != 1 {
		t.Fatalf("wins = %d errs=%v", wins, errs)
	}
}

func TestReconcileExpiredManagedClaimsDoesNotInferBusinessSuccess(t *testing.T) {
	db := openTraffic(t)
	missingKey := fmt.Sprintf("reliability-missing-%d", time.Now().UnixNano())
	foundKey := fmt.Sprintf("reliability-found-%d", time.Now().UnixNano())
	t.Cleanup(func() {
		db.Where("idempotency_key in ?", []string{missingKey, foundKey}).Delete(&RequestHistory{})
	})
	past := time.Now().Add(-5 * time.Minute)
	paymentID := int64(4)
	rows := []RequestHistory{
		{IdempotencyKey: missingKey, RequestMethod: "POST", RequestURL: "/api/payments", RequestParams: "sha256:missing", BusinessType: "PAYMENT_CREATE", BusinessStatus: "PROCESSING", Generation: 1, Owner: "test-owner", CreatedAt: past, UpdatedAt: past},
		{IdempotencyKey: foundKey, RequestMethod: "POST", RequestURL: "/api/payments", RequestParams: "sha256:found", BusinessType: "PAYMENT_CREATE", BusinessID: &paymentID, BusinessStatus: "PROCESSING", Generation: 1, Owner: "test-owner", CreatedAt: past, UpdatedAt: past},
	}
	if err := db.Create(&rows).Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Exec("UPDATE sys_request_history SET created_at = ?, updated_at = ? WHERE idempotency_key IN ?", past, past, []string{missingKey, foundKey}).Error; err != nil {
		t.Fatal(err)
	}
	if _, err := ReconcileStale(db, time.Now()); err != nil {
		t.Fatal(err)
	}
	var missing, found RequestHistory
	if err := db.Where("idempotency_key = ?", missingKey).First(&missing).Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Where("idempotency_key = ?", foundKey).First(&found).Error; err != nil {
		t.Fatal(err)
	}
	if missing.BusinessStatus != "FAILED" || found.BusinessStatus != "FAILED" {
		t.Fatalf("missing=%s found=%s", missing.BusinessStatus, found.BusinessStatus)
	}
}
