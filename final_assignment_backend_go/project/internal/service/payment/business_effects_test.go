package payment

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/realtime"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"testing"
)

func TestPaymentEffectsUseOwnerAfterCommitAndSkipReplayRollback(t *testing.T) {
	db := mysqltest.Open(t, &domain.PaymentRecord{}, &domain.FineInformation{}, &domain.DriverInformation{}, &domain.UserManagement{}, &reliability.RequestHistory{})
	user := domain.UserManagement{Username: "payment-owner"}
	if err := db.Create(&user).Error; err != nil {
		t.Fatal(err)
	}
	id := int64(user.UserID)
	driver := domain.DriverInformation{AuthUserID: &id}
	if err := db.Create(&driver).Error; err != nil {
		t.Fatal(err)
	}
	fine := domain.FineInformation{DriverID: &driver.DriverID, FineAmount: 100, TotalAmount: 100, PaymentStatus: "Unpaid"}
	if err := db.Create(&fine).Error; err != nil {
		t.Fatal(err)
	}
	owner, cancel := realtime.Default.Subscribe(uint64(user.UserID))
	defer cancel()
	other, stop := realtime.Default.Subscribe(uint64(user.UserID) + 100)
	defer stop()
	svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
	input := func() *domain.PaymentRecord {
		return &domain.PaymentRecord{FineID: int64(fine.FineID), PaymentAmount: 100, RefundAmount: 30, PaymentStatus: "Refunded", PaymentMethod: "Cash", PayerName: "QA"}
	}
	if err := svc.CheckAndInsertIdempotency("effect-create", input(), "create"); err != nil {
		t.Fatal(err)
	}
	select {
	case value := <-owner:
		event := value.(map[string]any)
		if event["newStatus"] != "Refunded" || event["settlementStatus"] != "Partial" {
			t.Fatalf("mixed statuses: %#v", event)
		}
	default:
		t.Fatal("committed owner effect missing")
	}
	if err := svc.CheckAndInsertIdempotency("effect-create", input(), "create"); !errors.Is(err, ErrPaymentDuplicate) {
		t.Fatalf("replay=%v", err)
	}
	if err := db.Callback().Update().Before("gorm:update").Register("test:fail_effect_commit", func(tx *gorm.DB) {
		if tx.Statement.Schema != nil && tx.Statement.Schema.Table == "sys_request_history" {
			if updates, ok := tx.Statement.Dest.(map[string]any); ok && updates["business_status"] == "SUCCESS" {
				tx.AddError(errors.New("completion rejected"))
			}
		}
	}); err != nil {
		t.Fatal(err)
	}
	if err := svc.CheckAndInsertIdempotency("effect-rollback", input(), "create"); err == nil {
		t.Fatal("rollback test unexpectedly succeeded")
	}
	select {
	case event := <-owner:
		t.Fatalf("replay/rollback emitted %#v", event)
	default:
	}
	select {
	case event := <-other:
		t.Fatalf("unrelated user received %#v", event)
	default:
	}
}

func TestPaymentReassignmentRefreshesBothOwnersWithoutLeakingNewPayment(t *testing.T) {
	for _, managed := range []bool{false, true} {
		t.Run(map[bool]string{false: "direct", true: "ledger"}[managed], func(t *testing.T) {
			db := mysqltest.Open(t, &domain.PaymentRecord{}, &domain.FineInformation{}, &domain.DriverInformation{}, &domain.UserManagement{}, &reliability.RequestHistory{})
			users := []domain.UserManagement{{Username: "old-fine-owner"}, {Username: "new-fine-owner"}}
			fines := make([]domain.FineInformation, 2)
			for i := range users {
				if err := db.Create(&users[i]).Error; err != nil {
					t.Fatal(err)
				}
				id := int64(users[i].UserID)
				driver := domain.DriverInformation{AuthUserID: &id}
				if err := db.Create(&driver).Error; err != nil {
					t.Fatal(err)
				}
				fines[i] = domain.FineInformation{DriverID: &driver.DriverID, FineAmount: 100, TotalAmount: 100, UnpaidAmount: 100, PaymentStatus: "Unpaid"}
				if err := db.Create(&fines[i]).Error; err != nil {
					t.Fatal(err)
				}
			}
			svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
			item := domain.PaymentRecord{FineID: int64(fines[0].FineID), PaymentAmount: 100, PaymentStatus: "Success", PaymentMethod: "Cash", PayerName: "QA"}
			if err := svc.CreatePayment(&item); err != nil {
				t.Fatal(err)
			}
			oldOwner, cancel := realtime.Default.Subscribe(uint64(users[0].UserID))
			defer cancel()
			newOwner, stop := realtime.Default.Subscribe(uint64(users[1].UserID))
			defer stop()
			item.FineID = int64(fines[1].FineID)
			var err error
			if managed {
				err = svc.CheckAndInsertIdempotency("effect-reassign", &item, "update")
			} else {
				err = svc.UpdatePayment(&item)
			}
			if err != nil {
				t.Fatal(err)
			}
			select {
			case value := <-oldOwner:
				event := value.(map[string]any)
				if event["fineId"] != int64(fines[0].FineID) || event["settlementStatus"] != "Unpaid" {
					t.Fatalf("wrong old fine snapshot: %#v", event)
				}
				if _, exists := event["paymentId"]; exists {
					t.Fatalf("old owner received newly owned payment: %#v", event)
				}
			default:
				t.Fatal("old fine owner received no committed refresh")
			}
			select {
			case value := <-newOwner:
				event := value.(map[string]any)
				if event["fineId"] != int64(fines[1].FineID) || event["paymentId"] != item.PaymentID || event["settlementStatus"] != "Paid" {
					t.Fatalf("wrong new owner snapshot: %#v", event)
				}
			default:
				t.Fatal("new fine owner received no committed refresh")
			}
		})
	}
}
