package domain

import (
	"encoding/json"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"strings"
	"testing"
	"time"
)

func TestBusinessLocalDateTimeIsNotConvertedByUTCConnection(t *testing.T) {
	db := mysqltest.Open(t, &OffenseInformation{}, &AppealManagement{}, &PaymentRecord{}, &DeductionInformation{}, &LoginLog{}, &OperationLog{}, &BackupRestore{}, &AppealReview{})
	wall, err := time.Parse(time.RFC3339, "2026-12-31T09:30:00+08:00")
	if err != nil {
		t.Fatal(err)
	}
	items := []any{&OffenseInformation{OffenseTime: wall}, &AppealManagement{AppealTime: wall}, &PaymentRecord{PaymentTime: &wall}, &DeductionInformation{DeductionTime: wall}, &LoginLog{LoginTime: wall}, &OperationLog{OperationTime: wall}, &BackupRestore{BackupTime: wall}, &AppealReview{ReviewTime: wall}}
	for _, item := range items {
		if err := db.Create(item).Error; err != nil {
			t.Fatal(err)
		}
		if err := db.First(item).Error; err != nil {
			t.Fatal(err)
		}
		body, err := json.Marshal(item)
		if err != nil {
			t.Fatal(err)
		}
		if !strings.Contains(string(body), `"2026-12-31T09:30:00"`) {
			t.Fatalf("wall-clock datetime changed: %s", body)
		}
	}
}
