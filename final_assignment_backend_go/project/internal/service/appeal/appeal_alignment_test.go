package appeal

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"testing"
	"time"
)

func TestAppealEditPreservesWorkflowAndLinksCreation(t *testing.T) {
	db := mysqltest.Open(t, &domain.AppealManagement{}, &domain.OffenseInformation{}, &reliability.RequestHistory{})
	driver := 12
	offense := domain.OffenseInformation{DriverID: &driver, ProcessStatus: "Processed", OffenseTime: time.Now()}
	if err := db.Create(&offense).Error; err != nil {
		t.Fatal(err)
	}
	svc := NewAppealManagementService(repo.NewAppealManagementRepo(db))
	input := domain.AppealManagement{OffenseID: offense.OffenseID, AppealReason: "reason"}
	row, err := svc.CheckAndInsertIdempotency("create-link", &input, "create")
	if err != nil {
		t.Fatal(err)
	}
	if row.DriverID == nil || *row.DriverID != driver {
		t.Fatal("driver not derived from offense")
	}
	if err := db.First(&offense, offense.OffenseID).Error; err != nil {
		t.Fatal(err)
	}
	if offense.ProcessStatus != "Appealing" {
		t.Fatalf("offense status=%s", offense.ProcessStatus)
	}
	edit := domain.AppealManagement{AppealID: row.AppealID, AppealReason: "edited", ProcessStatus: "Approved"}
	saved, err := svc.CheckAndInsertIdempotency("edit-link", &edit, "update")
	if err != nil {
		t.Fatal(err)
	}
	if saved.ProcessStatus != "Unprocessed" || saved.OffenseID != offense.OffenseID || saved.AppealNumber == "" {
		t.Fatalf("ordinary edit overwrote authority: %#v", saved)
	}
}
