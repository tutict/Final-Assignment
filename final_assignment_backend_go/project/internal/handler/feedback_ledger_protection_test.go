package handler

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/business"
	"final_assignment_backend_go/project/internal/service/system"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/gin-gonic/gin"
)

func TestProgressCannotRewriteFeedbackOwnershipLedger(t *testing.T) {
	for _, statusRoute := range []bool{false, true} {
		t.Run(fmt.Sprint(statusRoute), func(t *testing.T) {
			db := mysqltest.Open(t, &domain.UserManagement{}, &reliability.RequestHistory{})
			if err := db.Exec("ALTER TABLE sys_request_history ADD COLUMN deleted_at DATETIME NULL, ADD COLUMN request_ip VARCHAR(45) NULL").Error; err != nil {
				t.Fatal(err)
			}
			feedback := business.NewConsultationFeedbackService(db)
			if err := feedback.EnsureTable(); err != nil {
				t.Fatal(err)
			}
			body := map[string]any{"content": "account-owned feedback"}
			if _, _, err := feedback.Create("owner", false, body, "protected-feedback", 1); err != nil {
				t.Fatal(err)
			}
			var history reliability.RequestHistory
			if err := db.Where("business_type = ?", "FEEDBACK_CREATE").First(&history).Error; err != nil {
				t.Fatal(err)
			}
			router := gin.New()
			router.Use(func(c *gin.Context) { c.Set("username", "staff"); c.Set("roles", []string{"ADMIN"}); c.Next() })
			NewProgressHandler(system.NewProgressItemService(repo.NewProgressItemRepo(db))).RegisterRoutes(router)
			path := fmt.Sprintf("/api/progress/%d", history.ID)
			payload := `{"status":"Processing","title":"changed ledger"}`
			if statusRoute {
				path += "/status?newStatus=Processing"
				payload = ""
			}
			request := httptest.NewRequest(http.MethodPut, path, strings.NewReader(payload))
			request.Header.Set("Content-Type", "application/json")
			response := httptest.NewRecorder()
			router.ServeHTTP(response, request)
			if response.Code != http.StatusConflict {
				t.Errorf("managed feedback ledger changed: HTTP %d %s", response.Code, response.Body.String())
			}
			response = httptest.NewRecorder()
			router.ServeHTTP(response, httptest.NewRequest(http.MethodDelete, fmt.Sprintf("/api/progress/%d", history.ID), nil))
			if response.Code != http.StatusConflict {
				t.Errorf("managed feedback ledger deleted: HTTP %d", response.Code)
			}
			items, err := feedback.List("renamed-owner", false, 1)
			if err != nil || len(items) != 1 {
				t.Errorf("progress edit lost feedback ownership: %v %#v", err, items)
			}
			if _, created, err := feedback.Create("renamed-owner", false, body, "protected-feedback", 1); err != nil || created {
				t.Errorf("progress edit broke original replay: %v created=%v", err, created)
			}
			if _, err := feedback.Update("renamed-owner", false, items[0]["feedbackId"].(int64), map[string]any{"content": "owner edit"}, 1); err != nil {
				t.Errorf("owner cannot edit: %v", err)
			}
			request = httptest.NewRequest(http.MethodPost, "/api/progress", strings.NewReader(`{"title":"ordinary","status":"Pending","details":"original"}`))
			request.Header.Set("Content-Type", "application/json")
			request.Header.Set("Idempotency-Key", "ordinary-progress")
			response = httptest.NewRecorder()
			router.ServeHTTP(response, request)
			if response.Code != http.StatusCreated {
				t.Fatalf("ordinary progress create: %d %s", response.Code, response.Body.String())
			}
			var ordinary domain.SysRequestHistory
			if err := db.Where("idempotency_key=?", "ordinary-progress").First(&ordinary).Error; err != nil {
				t.Fatal(err)
			}
			request = httptest.NewRequest(http.MethodPut, fmt.Sprintf("/api/progress/%d", ordinary.ID), strings.NewReader(`{"status":"Completed","details":"edited"}`))
			request.Header.Set("Content-Type", "application/json")
			response = httptest.NewRecorder()
			router.ServeHTTP(response, request)
			if response.Code != http.StatusOK {
				t.Fatalf("ordinary progress edit: %d %s", response.Code, response.Body.String())
			}
			response = httptest.NewRecorder()
			router.ServeHTTP(response, httptest.NewRequest(http.MethodDelete, fmt.Sprintf("/api/progress/%d", ordinary.ID), nil))
			if response.Code != http.StatusNoContent {
				t.Fatalf("ordinary progress delete: %d %s", response.Code, response.Body.String())
			}
		})
	}
}
