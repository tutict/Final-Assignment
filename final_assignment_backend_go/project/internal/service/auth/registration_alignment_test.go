package auth

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"gorm.io/gorm"
	"testing"
)

func TestRegistrationRollsBackRoleBindingFailure(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{})
	if err := db.Exec("INSERT INTO sys_role (role_name,role_code) VALUES ('User','USER')").Error; err != nil {
		t.Fatal(err)
	}
	if err := db.Callback().Create().Before("gorm:create").Register("test:fail_role", func(tx *gorm.DB) {
		if tx.Statement.Table == "sys_user_role" {
			tx.AddError(errors.New("role binding failed"))
		}
	}); err != nil {
		t.Fatal(err)
	}
	svc := NewAuthWsService(repo.NewAuthAccountRepo(db), nil)
	if _, err := svc.RegisterUser(RegisterRequest{Username: "new-user", Password: "new-password"}); err == nil {
		t.Fatal("registration ignored role binding failure")
	}
	var count int64
	if err := db.Model(&domain.UserManagement{}).Count(&count).Error; err != nil {
		t.Fatal(err)
	}
	if count != 0 {
		t.Fatalf("partial registration persisted %d users", count)
	}
}

func TestRegistrationCreatesLinkedDriverAndUserRole(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{})
	svc := NewAuthWsService(repo.NewAuthAccountRepo(db), nil)
	if _, err := svc.RegisterUser(RegisterRequest{Username: "public-user", Password: "new-password"}); err != nil {
		t.Fatal(err)
	}
	var user domain.UserManagement
	if err := db.Where("username = ?", "public-user").First(&user).Error; err != nil {
		t.Fatal(err)
	}
	var driver domain.DriverInformation
	if err := db.Where("auth_user_id = ?", user.UserID).First(&driver).Error; err != nil {
		t.Fatal(err)
	}
	if driver.CurrentPoints != 12 || driver.Status != "Active" {
		t.Fatalf("driver defaults=%#v", driver)
	}
	var role domain.RoleManagement
	if err := db.Where("role_code = ?", "USER").First(&role).Error; err != nil {
		t.Fatal(err)
	}
	var relation domain.SysUserRole
	if err := db.Where("user_id = ? AND role_id = ?", user.UserID, role.RoleID).First(&relation).Error; err != nil {
		t.Fatal(err)
	}
}
