package payment

import (
	"errors"
	"sync/atomic"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
)

func TestWorkflowMarksPartiallySettledFineOverdue(t *testing.T) {
	db := mysqltest.Open(t, &domain.FineInformation{}, &domain.PaymentRecord{}, &domain.DriverInformation{}, &domain.UserManagement{}, &reliability.RequestHistory{})
	fine := domain.FineInformation{FineAmount: 100, TotalAmount: 100, UnpaidAmount: 100, PaymentStatus: "Unpaid"}
	if err := db.Create(&fine).Error; err != nil {
		t.Fatal(err)
	}
	svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
	item := domain.PaymentRecord{FineID: int64(fine.FineID), PaymentAmount: 30, PaymentStatus: "Success", PaymentMethod: "Cash", PayerName: "QA"}
	if err := svc.CreatePayment(&item); err != nil {
		t.Fatal(err)
	}
	if err := db.First(&fine, fine.FineID).Error; err != nil {
		t.Fatal(err)
	}
	if fine.PaymentStatus != "Partial" {
		t.Fatalf("fixture settlement: %#v", fine)
	}
	if _, err := svc.TriggerEvent(item.PaymentID, "MARK_OVERDUE", "partial-fine-overdue"); err != nil {
		t.Fatalf("partial fine cannot become overdue: %v", err)
	}
	if err := db.First(&fine, fine.FineID).Error; err != nil {
		t.Fatal(err)
	}
	if fine.PaymentStatus != "Overdue" || fine.PaidAmount != 30 || fine.UnpaidAmount != 70 {
		t.Fatalf("wrong settlement after workflow: %#v", fine)
	}
	actual, err := svc.FindByID(item.PaymentID)
	if err != nil || actual.PaymentStatus != "Success" || actual.PaymentAmount != 30 {
		t.Fatalf("workflow changed payment attempt: %#v %v", actual, err)
	}
}

func TestSettlementStatusCannotMutateReassignedFine(t *testing.T) {
	for _, workflow := range []bool{false, true} {
		for _, status := range []string{"Waived", "Overdue"} {
			t.Run(status+map[bool]string{false: "/status", true: "/workflow"}[workflow], func(t *testing.T) {
				db := mysqltest.Open(t, &domain.FineInformation{}, &domain.PaymentRecord{}, &domain.DriverInformation{}, &domain.UserManagement{}, &reliability.RequestHistory{})
				fines := []domain.FineInformation{{FineAmount: 100, TotalAmount: 100, PaymentStatus: "Unpaid"}, {FineAmount: 100, TotalAmount: 100, PaymentStatus: "Unpaid"}}
				for i := range fines {
					if err := db.Create(&fines[i]).Error; err != nil {
						t.Fatal(err)
					}
				}
				svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
				item := domain.PaymentRecord{FineID: int64(fines[0].FineID), PaymentAmount: 30, PaymentStatus: "Pending", PaymentMethod: "Cash", PayerName: "QA"}
				if err := svc.CreatePayment(&item); err != nil {
					t.Fatal(err)
				}
				entered, release := make(chan struct{}), make(chan struct{})
				var once atomic.Bool
				if err := db.Callback().Query().After("gorm:query").Register("test:settlement_snapshot", func(tx *gorm.DB) {
					if _, ok := tx.Statement.Dest.(*domain.PaymentRecord); ok && once.CompareAndSwap(false, true) {
						close(entered)
						<-release
					}
				}); err != nil {
					t.Fatal(err)
				}
				done := make(chan error, 1)
				go func() {
					var err error
					if workflow {
						event := map[string]string{"Waived": "WAIVE_FINE", "Overdue": "MARK_OVERDUE"}[status]
						_, err = svc.TriggerEvent(item.PaymentID, event, "stale-workflow")
					} else {
						_, err = svc.UpdatePaymentStatus(item.PaymentID, status, "stale-status")
					}
					done <- err
				}()
				select {
				case <-entered:
				case <-time.After(5 * time.Second):
					close(release)
					t.Fatal("status did not reach original payment read")
				}
				item.FineID = int64(fines[1].FineID)
				if err := svc.UpdatePayment(&item); err != nil {
					close(release)
					t.Fatal(err)
				}
				close(release)
				select {
				case err := <-done:
					if !errors.Is(err, ErrPaymentOptimisticLock) {
						t.Errorf("stale settlement command succeeded: %v", err)
					}
				case <-time.After(5 * time.Second):
					t.Fatal("settlement command did not finish")
				}
				for i := range fines {
					if err := db.First(&fines[i], fines[i].FineID).Error; err != nil {
						t.Fatal(err)
					}
					if fines[i].PaymentStatus != "Unpaid" {
						t.Errorf("stale command changed fine %d: %#v", i, fines[i])
					}
				}
			})
		}
	}
}
