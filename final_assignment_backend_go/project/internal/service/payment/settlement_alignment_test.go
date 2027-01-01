package payment

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"testing"
)

func TestPaymentRefundReconcilesFineAndDelete(t *testing.T) {
	db := mysqltest.Open(t, &domain.FineInformation{}, &domain.PaymentRecord{}, &reliability.RequestHistory{})
	fine := domain.FineInformation{FineAmount: 100, TotalAmount: 100, PaymentStatus: "Unpaid", UnpaidAmount: 100}
	if err := db.Create(&fine).Error; err != nil {
		t.Fatal(err)
	}
	svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
	input := domain.PaymentRecord{FineID: int64(fine.FineID), PaymentAmount: 100, RefundAmount: 30, PaymentStatus: "Refunded", PaymentMethod: "Cash", PayerName: "QA"}
	if err := svc.CheckAndInsertIdempotency("net-refund", &input, "create"); err != nil {
		t.Fatal(err)
	}
	if err := db.First(&fine, fine.FineID).Error; err != nil {
		t.Fatal(err)
	}
	if fine.PaidAmount != 70 || fine.UnpaidAmount != 30 || fine.PaymentStatus != "Partial" {
		t.Fatalf("refund settlement=%#v", fine)
	}
	if err := svc.DeletePayment(input.PaymentID); err != nil {
		t.Fatal(err)
	}
	if err := db.First(&fine, fine.FineID).Error; err != nil {
		t.Fatal(err)
	}
	if fine.PaidAmount != 0 || fine.UnpaidAmount != 100 || fine.PaymentStatus != "Unpaid" {
		t.Fatalf("delete settlement=%#v", fine)
	}
}
