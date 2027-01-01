package app

import (
	"encoding/json"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/handler"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/appeal"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"fmt"
	"github.com/gin-gonic/gin"
	"net/http/httptest"
	"testing"
	"time"
)

func TestGinAppealPageHasRealTotals(t *testing.T) {
	db := mysqltest.Open(t, &domain.AppealManagement{})
	for i := 1; i <= 55; i++ {
		row := domain.AppealManagement{AppealNumber: fmt.Sprintf("QA-%03d", i), AppealTime: time.Now(), AppellantName: "QA"}
		if err := db.Create(&row).Error; err != nil {
			t.Fatal(err)
		}
	}
	router := gin.New()
	router.Use(func(c *gin.Context) { c.Set("normalizedRoles", []string{"ADMIN"}); c.Set("role", "ADMIN"); c.Next() })
	registerAppealRoutes(router, handler.NewAppealHandler(appeal.NewAppealManagementService(repo.NewAppealManagementRepo(db))))
	res := httptest.NewRecorder()
	router.ServeHTTP(res, httptest.NewRequest("GET", "/api/appeals/page?page=2&size=50&search=QA", nil))
	if res.Code != 200 {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	var page struct {
		Content []domain.AppealManagement
		Total   int
		Page    int
		Size    int
	}
	if err := json.Unmarshal(res.Body.Bytes(), &page); err != nil {
		t.Fatal(err)
	}
	if len(page.Content) != 5 || page.Total != 55 || page.Page != 2 || page.Size != 50 {
		t.Fatalf("incomplete page: %#v", page)
	}
}
