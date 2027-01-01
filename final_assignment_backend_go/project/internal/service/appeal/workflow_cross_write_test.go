package appeal_test

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/appeal"
	"final_assignment_backend_go/project/internal/service/statemachine"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"sync/atomic"
	"testing"
	"time"
)

func TestOrdinaryAppealUpdateCannotUndoWorkflowApproval(t *testing.T) {
	db := mysqltest.Open(t, &domain.AppealManagement{}, &reliability.RequestHistory{})
	row := domain.AppealManagement{ProcessStatus: statemachine.AppealStateUnderReview, AppealTime: time.Now().UTC()}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	entered := make(chan struct{})
	release := make(chan struct{})
	var first atomic.Bool
	if err := db.Callback().Query().After("gorm:query").Register("test:pause_crud_snapshot", func(tx *gorm.DB) {
		if _, ok := tx.Statement.Dest.(*domain.AppealManagement); ok && first.CompareAndSwap(false, true) {
			close(entered)
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := appeal.NewAppealManagementService(repo.NewAppealManagementRepo(db))
	done := make(chan error, 1)
	go func() {
		_, err := svc.CheckAndInsertIdempotency("crud", &domain.AppealManagement{AppealID: row.AppealID, AppealTime: row.AppealTime}, "update")
		done <- err
	}()
	<-entered
	workflow := statemachine.NewWorkflowService(db, nil, nil)
	_, workflowErr := workflow.TriggerAppealEvent(int64(row.AppealID), "APPROVE", "approve", "")
	close(release)
	if workflowErr != nil {
		t.Fatal(workflowErr)
	}
	if err := <-done; err == nil {
		t.Fatal("stale ordinary update reported success")
	}
	var saved domain.AppealManagement
	if err := db.First(&saved, row.AppealID).Error; err != nil {
		t.Fatal(err)
	}
	if saved.ProcessStatus != statemachine.AppealStateApproved {
		t.Fatalf("approval overwritten: %s", saved.ProcessStatus)
	}
}
