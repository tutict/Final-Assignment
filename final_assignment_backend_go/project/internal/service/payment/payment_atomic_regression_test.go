package payment

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"testing"
)

func paymentDatabaseFixture(t *testing.T) (*PaymentRecordService, *gorm.DB) {
	t.Helper()
	db := mysqltest.Open(t, &domain.PaymentRecord{}, &domain.FineInformation{}, &reliability.RequestHistory{})
	if err := db.Create(&domain.FineInformation{FineID: 1, FineAmount: 10, TotalAmount: 10, PaymentStatus: "Unpaid"}).Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Exec("CREATE UNIQUE INDEX test_payment_key ON sys_request_history(idempotency_key(191))").Error; err != nil {
		t.Fatal(err)
	}
	raw, err := db.DB()
	if err != nil {
		t.Fatal(err)
	}
	pool := reliability.NewLedgerPool(raw)
	db.ConnPool = pool
	db.Statement.ConnPool = pool
	reliability.Install(db)
	previous := publishPaymentCreated
	publishPaymentCreated = func(string, *domain.PaymentRecord) error { return nil }
	t.Cleanup(func() { publishPaymentCreated = previous })
	return NewPaymentRecordService(repo.NewPaymentRecordRepo(db)), db
}

func TestPaymentWriteRollsBackWhenLedgerCompletionFails(t *testing.T) {
	svc, db := paymentDatabaseFixture(t)
	failure := errors.New("synthetic ledger completion failure")
	if err := db.Callback().Update().Before("gorm:update").Register("test:reject_completion", func(tx *gorm.DB) {
		if tx.Statement.Schema == nil || tx.Statement.Schema.Table != "sys_request_history" {
			return
		}
		status := ""
		switch v := tx.Statement.Dest.(type) {
		case *reliability.RequestHistory:
			status = v.BusinessStatus
		case map[string]any:
			status, _ = v["business_status"].(string)
		}
		if status == "SUCCESS" {
			tx.AddError(failure)
		}
	}); err != nil {
		t.Fatal(err)
	}
	pay := &domain.PaymentRecord{FineID: 1, PaymentAmount: 10, PaymentMethod: "Cash", PayerName: "synthetic"}
	if err := svc.CheckAndInsertIdempotency("atomic-test", pay, "create"); !errors.Is(err, failure) {
		t.Fatalf("completion error=%v", err)
	}
	var count int64
	if err := db.Model(&domain.PaymentRecord{}).Count(&count).Error; err != nil {
		t.Fatal(err)
	}
	if count != 0 {
		t.Fatalf("ledger failure left %d committed payments", count)
	}
}

func TestPaymentStatusCompletesItsLedger(t *testing.T) {
	svc, db := paymentDatabaseFixture(t)
	version := 0
	pay := &domain.PaymentRecord{FineID: 1, PaymentAmount: 10, PaymentMethod: "Cash", PayerName: "synthetic", PaymentStatus: "Unpaid", Version: &version}
	if err := svc.CreatePayment(pay); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.UpdatePaymentStatus(pay.PaymentID, "Paid", "status-test"); err != nil {
		t.Fatal(err)
	}
	var row reliability.RequestHistory
	if err := db.Where("idempotency_key = ?", "status-test").First(&row).Error; err != nil {
		t.Fatal(err)
	}
	if row.BusinessStatus != "SUCCESS" {
		t.Fatalf("successful payment status left ledger=%s", row.BusinessStatus)
	}
}
