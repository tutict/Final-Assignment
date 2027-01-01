package driver

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"testing"
	"time"
)

func TestDriverEditPreservesSystemFieldsAndSyncsLinkedAccount(t *testing.T) {
	db := mysqltest.Open(t, &domain.DriverInformation{}, &domain.UserManagement{})
	account := domain.UserManagement{UserID: 42, Username: "linked", RealName: "before"}
	other := domain.UserManagement{UserID: 7, Username: "unrelated", RealName: "keep"}
	for _, u := range []*domain.UserManagement{&account, &other} {
		if err := db.Create(u).Error; err != nil {
			t.Fatal(err)
		}
	}
	link := int64(42)
	now := time.Now().UTC().Truncate(time.Second)
	before := domain.DriverInformation{DriverID: 7, AuthUserID: &link, Name: "before", CurrentPoints: 9, TotalDeductedPoints: 3, CreatedAt: &now, CreatedBy: "original", DriverLicenseNumber: "license"}
	if err := db.Create(&before).Error; err != nil {
		t.Fatal(err)
	}
	svc := NewDriverInformationService(repo.NewDriverInformationRepo(db))
	edit := domain.DriverInformation{DriverID: 7, Name: "after", ContactNumber: "13800000000", Email: "new@example.com"}
	if err := svc.CheckAndInsertIdempotency("", &edit, "update"); err != nil {
		t.Fatal(err)
	}
	after, err := svc.GetDriverById(7)
	if err != nil {
		t.Fatal(err)
	}
	if after.AuthUserID == nil || *after.AuthUserID != 42 || after.CurrentPoints != 9 || after.TotalDeductedPoints != 3 || after.CreatedBy != "original" || after.DriverLicenseNumber != "license" {
		t.Fatalf("protected fields lost: %#v", after)
	}
	if err := db.First(&account, "user_id = ?", 42).Error; err != nil {
		t.Fatal(err)
	}
	if account.RealName != "after" || account.ContactNumber != "13800000000" || account.Email != "new@example.com" {
		t.Fatalf("linked account not synchronized: %#v", account)
	}
	if err := db.First(&other, "user_id = ?", 7).Error; err != nil {
		t.Fatal(err)
	}
	if other.RealName != "keep" {
		t.Fatal("unrelated account modified")
	}
}

func TestDriverEditKeepsNullOptionalEnumAndUniqueColumns(t *testing.T) {
	db := mysqltest.Open(t, &domain.DriverInformation{}, &domain.UserManagement{})
	if err := db.Exec("ALTER TABLE driver_information MODIFY gender ENUM('Male','Female','Other') NULL, MODIFY id_card_number VARCHAR(18) NULL, MODIFY driver_license_number VARCHAR(50) NULL, ADD UNIQUE KEY test_id_card(id_card_number), ADD UNIQUE KEY test_license(driver_license_number)").Error; err != nil {
		t.Fatal(err)
	}
	svc := NewDriverInformationService(repo.NewDriverInformationRepo(db))
	for _, name := range []string{"first", "second"} {
		row := domain.DriverInformation{Name: name}
		if err := svc.CreateDriver(&row); err != nil {
			t.Fatal(err)
		}
		patch := domain.DriverInformation{DriverID: row.DriverID, Name: name + " edited"}
		if err := svc.CheckAndInsertIdempotency("", &patch, "update"); err != nil {
			t.Fatal(err)
		}
	}
}
