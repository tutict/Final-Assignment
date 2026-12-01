package statemachine

import (
	"sync"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/offense"
	paymentsvc "final_assignment_backend_go/project/internal/service/payment"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
)

func TestConcurrentOffenseEventsCannotOverwriteSameSnapshot(t *testing.T) {
	db := mysqltest.Open(t, &domain.OffenseInformation{})
	row := domain.OffenseInformation{ProcessStatus: OffenseStateProcessing, OffenseTime: time.Now().UTC()}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	arrived := make(chan struct{}, 2)
	release := make(chan struct{})
	if err := db.Callback().Query().After("gorm:query").Register("test:offense_snapshots", func(tx *gorm.DB) {
		if item, ok := tx.Statement.Dest.(*domain.OffenseInformation); ok && item.ProcessStatus == OffenseStateProcessing {
			arrived <- struct{}{}
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := NewWorkflowService(db, offense.NewOffenseInformationService(repo.NewOffenseInformationRepo(db)), nil)
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i, event := range []string{"COMPLETE_PROCESSING", "CANCEL"} {
		wg.Add(1)
		go func(i int, event string) {
			defer wg.Done()
			_, errs[i] = svc.TriggerOffenseEvent(int64(row.OffenseID), event)
		}(i, event)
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
		t.Fatalf("same-snapshot offense winners=%d errors=%v", winners, errs)
	}
}

func TestConcurrentAppealEventsCannotOverwriteSameSnapshot(t *testing.T) {
	db := mysqltest.Open(t, &domain.AppealManagement{}, &reliability.RequestHistory{})
	row := domain.AppealManagement{ProcessStatus: AppealStateUnderReview, AppealTime: time.Now().UTC()}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	arrived := make(chan struct{}, 2)
	release := make(chan struct{})
	if err := db.Callback().Query().After("gorm:query").Register("test:appeal_snapshots", func(tx *gorm.DB) {
		if item, ok := tx.Statement.Dest.(*domain.AppealManagement); ok && item.ProcessStatus == AppealStateUnderReview {
			arrived <- struct{}{}
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := NewWorkflowService(db, nil, paymentsvc.NewPaymentRecordService(repo.NewPaymentRecordRepo(db)))
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i, event := range []string{"APPROVE", "REJECT"} {
		wg.Add(1)
		go func(i int, event string) {
			defer wg.Done()
			_, errs[i] = svc.TriggerAppealEvent(int64(row.AppealID), event, event, "reason")
		}(i, event)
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
		t.Fatalf("same-snapshot appeal winners=%d errors=%v", winners, errs)
	}
}
