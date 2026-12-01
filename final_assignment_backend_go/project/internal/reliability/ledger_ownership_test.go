package reliability

import (
	"errors"
	"testing"
	"time"
)

func TestExpiredClaimCannotCompleteReplacement(t *testing.T) {
	db := openTraffic(t)
	fp := Fingerprint("same")
	old, err := Acquire(db, "ownership", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
	if err != nil {
		t.Fatal(err)
	}
	if err := db.Exec("UPDATE sys_request_history SET updated_at = ? WHERE id = ?", time.Now().UTC().Add(-3*time.Minute), old.ID).Error; err != nil {
		t.Fatal(err)
	}
	next, err := Acquire(db, "ownership", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
	if err != nil {
		t.Fatal(err)
	}
	if next.Generation <= old.Generation {
		t.Fatal("replacement did not advance generation")
	}
	if err := Complete(db, old, 4); !errors.Is(err, ErrClaimLost) {
		t.Fatalf("old complete=%v", err)
	}
	if err := Fail(db, old, errors.New("late failure")); !errors.Is(err, ErrClaimLost) {
		t.Fatalf("old failure=%v", err)
	}
	if err := Complete(db, next, 4); err != nil {
		t.Fatal(err)
	}
	if _, err := Acquire(db, "ownership", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil); !errors.Is(err, ErrReplay) {
		t.Fatalf("completed replay=%v", err)
	}
}

func TestFailedClaimRetainsPayloadAndRejectsDifferentScope(t *testing.T) {
	db := openTraffic(t)
	fp := Fingerprint("same")
	c, err := Acquire(db, "failed-claim", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
	if err != nil {
		t.Fatal(err)
	}
	if err := Fail(db, c, errors.New("transient failure")); err != nil {
		t.Fatal(err)
	}
	if _, err := Acquire(db, "failed-claim", "PAYMENT_UPDATE", "PUT", "/api/payments/4", fp, nil); !errors.Is(err, ErrConflict) {
		t.Fatalf("different operation=%v", err)
	}
	if _, err := Acquire(db, "failed-claim", "PAYMENT_CREATE", "POST", "/api/payments", fp, nil); err != nil {
		t.Fatalf("matching retry=%v", err)
	}
}

func TestReconcileDoesNotBlindlyReleaseLegacyProcessing(t *testing.T) {
	db := openTraffic(t)
	past := time.Now().UTC().Add(-3 * time.Minute)
	row := RequestHistory{IdempotencyKey: "legacy", RequestMethod: "POST", RequestURL: "/api/payments", RequestParams: Fingerprint("old"), BusinessType: "PAYMENT_CREATE", BusinessStatus: "PROCESSING", CreatedAt: past, UpdatedAt: past}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	if changed, err := ReconcileStale(db, time.Now().UTC()); err != nil || changed != 0 {
		t.Fatalf("legacy reconcile changed=%d err=%v", changed, err)
	}
	if _, err := Acquire(db, "legacy", "PAYMENT_CREATE", "POST", "/api/payments", row.RequestParams, nil); !errors.Is(err, ErrInProgress) {
		t.Fatalf("legacy retry=%v", err)
	}
}
