package payment

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"sync"
	"testing"
)

func TestConcurrentLegacyNullVersionsHaveOneWinner(t *testing.T) {
	db := mysqltest.Open(t, &domain.FineInformation{}, &domain.PaymentRecord{})
	fine := domain.FineInformation{FineAmount: 100, TotalAmount: 100}
	if err := db.Create(&fine).Error; err != nil {
		t.Fatal(err)
	}
	row := domain.PaymentRecord{FineID: int64(fine.FineID), PaymentAmount: 100, PaymentMethod: "Cash", PayerName: "QA", PaymentStatus: "Pending"}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	arrived := make(chan struct{}, 2)
	release := make(chan struct{})
	if err := db.Callback().Query().After("gorm:query").Register("test:null_snapshots", func(tx *gorm.DB) {
		if item, ok := tx.Statement.Dest.(*domain.PaymentRecord); ok && item.PaymentID == row.PaymentID && item.Version == nil {
			arrived <- struct{}{}
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := NewPaymentRecordService(repo.NewPaymentRecordRepo(db))
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i := range errs {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			copy := row
			copy.Remarks = string(rune('A' + i))
			errs[i] = svc.UpdatePayment(&copy)
		}(i)
	}
	<-arrived
	<-arrived
	close(release)
	wg.Wait()
	winners := 0
	for _, err := range errs {
		if err == nil {
			winners++
		}
	}
	if winners != 1 {
		t.Fatalf("NULL snapshot winners=%d errors=%v", winners, errs)
	}
}
