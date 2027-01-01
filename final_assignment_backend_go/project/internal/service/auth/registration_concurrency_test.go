package auth

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"sync"
	"testing"
)

func TestConcurrentFirstRegistrationsShareCurrentUserRole(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{})
	if err := db.Exec("ALTER TABLE sys_role MODIFY role_code VARCHAR(50) NOT NULL, ADD UNIQUE KEY test_role_code(role_code)").Error; err != nil {
		t.Fatal(err)
	}
	arrived := make(chan struct{}, 2)
	release := make(chan struct{})
	if err := db.Callback().Query().After("gorm:query").Register("test:missing_user_role", func(tx *gorm.DB) {
		if item, ok := tx.Statement.Dest.(*domain.RoleManagement); ok && item.RoleCode == "" && tx.RowsAffected == 0 {
			arrived <- struct{}{}
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := NewAuthWsService(repo.NewAuthAccountRepo(db), nil)
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i, name := range []string{"first-user", "second-user"} {
		wg.Add(1)
		go func(i int, name string) {
			defer wg.Done()
			_, errs[i] = svc.RegisterUser(RegisterRequest{Username: name, Password: "new-password"})
		}(i, name)
	}
	<-arrived
	<-arrived
	close(release)
	wg.Wait()
	for _, err := range errs {
		if err != nil {
			t.Fatalf("first role registration failed: %v", err)
		}
	}
	var count int64
	db.Model(&domain.RoleManagement{}).Where("role_code = ?", "USER").Count(&count)
	if count != 1 {
		t.Fatalf("USER role count=%d", count)
	}
}
