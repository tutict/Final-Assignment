package app

import (
	"encoding/json"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/handler"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/driver"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/gin-gonic/gin"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestCalendarDatesSurviveUTCMySQLAndHTTP(t *testing.T) {
	db := mysqltest.Open(t, &domain.DriverInformation{})
	if err := db.Exec("ALTER TABLE driver_information MODIFY birthdate DATE, MODIFY first_license_date DATE, MODIFY issue_date DATE, MODIFY expiry_date DATE").Error; err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(handler.FlexibleLocalTimeBody(), func(c *gin.Context) { c.Set("normalizedRoles", []string{"ADMIN"}); c.Next() })
	service := driver.NewDriverInformationService(repo.NewDriverInformationRepo(db))
	handler.NewDriverInformationController(service, nil).RegisterRoutes(router)
	req := httptest.NewRequest("POST", "/api/drivers", strings.NewReader(`{"name":"QA","birthdate":"1992-06-01","firstLicenseDate":"2012-06-01","issueDate":"2025-01-01","expiryDate":"2035-01-01"}`))
	req.Header.Set("Content-Type", "application/json")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != 201 {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	var saved domain.DriverInformation
	if err := db.First(&saved).Error; err != nil {
		t.Fatal(err)
	}
	data, err := json.Marshal(saved)
	if err != nil {
		t.Fatal(err)
	}
	for _, expected := range []string{"1992-06-01", "2012-06-01", "2025-01-01", "2035-01-01"} {
		if !strings.Contains(string(data), expected) {
			t.Fatalf("calendar shifted, missing %s in %s", expected, data)
		}
	}
}
