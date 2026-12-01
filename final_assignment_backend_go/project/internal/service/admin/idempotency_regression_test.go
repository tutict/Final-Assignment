package admin

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"testing"
)

func TestUserMutationCanRetryAfterDatabaseFailure(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &reliability.RequestHistory{})
	svc := NewUserManagementService(repo.NewUserManagementRepo(db))
	failure := errors.New("synthetic user insert failure")
	failed := false
	if err := db.Callback().Create().Before("gorm:create").Register("test:fail_once", func(tx *gorm.DB) {
		if tx.Statement.Schema != nil && tx.Statement.Schema.Table == "sys_user" && !failed {
			failed = true
			tx.AddError(failure)
		}
	}); err != nil {
		t.Fatal(err)
	}
	input := func() *domain.UserManagement {
		return &domain.UserManagement{Username: "synthetic", Password: "correct-password"}
	}
	if err := svc.CheckAndInsertIdempotency("user-retry", input(), "create"); !errors.Is(err, failure) {
		t.Fatalf("initial failure=%v", err)
	}
	if err := svc.CheckAndInsertIdempotency("user-retry", input(), "create"); err != nil {
		t.Fatalf("retry was consumed: %v", err)
	}
	if err := svc.CheckAndInsertIdempotency("user-retry", input(), "create"); !errors.Is(err, reliability.ErrReplay) {
		t.Fatalf("completed replay=%v", err)
	}
	var count int64
	if err := db.Model(&domain.UserManagement{}).Count(&count).Error; err != nil {
		t.Fatal(err)
	}
	if count != 1 {
		t.Fatalf("committed users=%d", count)
	}
}
