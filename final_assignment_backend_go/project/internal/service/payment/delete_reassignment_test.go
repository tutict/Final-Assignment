package payment

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"sync/atomic"
	"testing"
)

func TestDeleteCannotMissReassignedFine(t *testing.T) {
	db := mysqltest.Open(t, &domain.PaymentRecord{}, &domain.FineInformation{})
	first := domain.FineInformation{FineAmount: 100, TotalAmount: 100}
	second := first
	for _, f := range []*domain.FineInformation{&first, &second} {
		if err := db.Create(f).Error; err != nil {
			t.Fatal(err)
		}
	}
	svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
	row := domain.PaymentRecord{FineID: int64(first.FineID), PaymentAmount: 100, PaymentStatus: "Success", PaymentMethod: "Cash", PayerName: "QA"}
	if err := svc.CreatePayment(&row); err != nil {
		t.Fatal(err)
	}
	entered := make(chan struct{})
	release := make(chan struct{})
	var once atomic.Bool
	if err := db.Callback().Query().After("gorm:query").Register("test:delete_snapshot", func(tx *gorm.DB) {
		if _, ok := tx.Statement.Dest.(*domain.PaymentRecord); ok && once.CompareAndSwap(false, true) {
			close(entered)
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	done := make(chan error, 1)
	go func() { done <- svc.DeletePayment(row.PaymentID) }()
	<-entered
	row.FineID = int64(second.FineID)
	if err := svc.UpdatePayment(&row); err != nil {
		close(release)
		t.Fatal(err)
	}
	close(release)
	if err := <-done; !errors.Is(err, ErrPaymentOptimisticLock) {
		t.Fatalf("stale delete succeeded or unexpected failure: %v", err)
	}
}
