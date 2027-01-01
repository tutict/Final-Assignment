package domain

import (
	"encoding/json"
	"strings"
	"testing"
	"time"
)

func TestCalendarFieldsRemainDates(t *testing.T) {
	d := time.Date(2026, 12, 31, 0, 0, 0, 0, time.FixedZone("local", 8*3600))
	for _, item := range []any{DriverInformation{Birthdate: &d, FirstLicenseDate: &d, IssueDate: &d, ExpiryDate: &d}, VehicleInformation{RegistrationDate: &d, FirstRegistrationDate: &d, InspectionExpiryDate: &d, InsuranceExpiryDate: &d}} {
		body, err := json.Marshal(item)
		if err != nil {
			t.Fatal(err)
		}
		if strings.Contains(string(body), "2026-12-31T") || strings.Count(string(body), `"2026-12-31"`) != 4 {
			t.Fatalf("calendar dates drift: %s", body)
		}
	}
}
