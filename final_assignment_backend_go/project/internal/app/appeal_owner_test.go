package app

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/handler"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/appeal"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/gin-gonic/gin"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestAppealCreationCannotUseAnotherDriversOffense(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.DriverInformation{}, &domain.OffenseInformation{}, &domain.AppealManagement{}, &reliability.RequestHistory{})
	user := domain.UserManagement{Username: "owner-one"}
	if err := db.Create(&user).Error; err != nil {
		t.Fatal(err)
	}
	id := int64(user.UserID)
	driver := domain.DriverInformation{AuthUserID: &id}
	if err := db.Create(&driver).Error; err != nil {
		t.Fatal(err)
	}
	other := driver.DriverID + 1
	offense := domain.OffenseInformation{DriverID: &other, OffenseTime: time.Now(), ProcessStatus: "Processed"}
	if err := db.Create(&offense).Error; err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("username", user.Username)
		c.Set("normalizedRoles", []string{"USER"})
		c.Next()
	})
	registerAppealRoutes(router, handler.NewAppealHandler(appeal.NewAppealManagementService(repo.NewAppealManagementRepo(db))))
	request := httptest.NewRequest("POST", "/api/appeals", strings.NewReader(`{"offenseId":1,"appealReason":"wrong owner","createdBy":"forged"}`))
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Idempotency-Key", "cross-owner")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, request)
	if res.Code < 400 || res.Code >= 500 {
		t.Fatalf("cross-owner creation status=%d body=%s", res.Code, res.Body.String())
	}
	var count int64
	db.Model(&domain.AppealManagement{}).Count(&count)
	if count != 0 {
		t.Fatal("cross-owner appeal persisted")
	}
}
