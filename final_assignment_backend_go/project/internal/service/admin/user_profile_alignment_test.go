package admin

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"golang.org/x/crypto/bcrypt"
	"testing"
)

func TestUserPatchPreservesDisabledStatusAndStableReplay(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &reliability.RequestHistory{})
	user := domain.UserManagement{Username: "QA", Status: "Locked", Password: "historical", Email: "old@example.com"}
	if err := db.Create(&user).Error; err != nil {
		t.Fatal(err)
	}
	svc := NewUserManagementService(repo.NewUserManagementRepo(db))
	email := "new@example.com"
	active := "Active"
	patch := domain.UserProfilePatch{Email: &email, Status: &active}
	first, err := svc.ApplyPatch("profile-stable", user.UserID, patch, "profile")
	if err != nil {
		t.Fatal(err)
	}
	if first.Status != "Locked" || first.Password != "historical" || first.Email != email {
		t.Fatalf("profile corrupted state: %#v", first)
	}
	if _, err := svc.ApplyPatch("profile-stable", user.UserID, patch, "profile"); !errors.Is(err, reliability.ErrReplay) {
		t.Fatalf("same patch was not replay: %v", err)
	}
	password := `"$2new-password"`
	saved, err := svc.ApplyPatch("password-stable", user.UserID, domain.UserProfilePatch{Password: &password, Status: &active}, "password")
	if err != nil {
		t.Fatal(err)
	}
	if saved.Status != "Locked" || bcrypt.CompareHashAndPassword([]byte(saved.Password), []byte(password)) != nil {
		t.Fatal("password command corrupted state or original password")
	}
	if _, err := svc.ApplyPatch("password-stable", user.UserID, domain.UserProfilePatch{Password: &password}, "password"); !errors.Is(err, reliability.ErrReplay) {
		t.Fatalf("same password was not replay: %v", err)
	}
}
