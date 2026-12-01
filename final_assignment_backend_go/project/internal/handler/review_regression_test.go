package handler

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"github.com/gin-gonic/gin"
	"io"
	"net/http/httptest"
	"strings"
	"testing"
)

type replayDriverStub struct{ DriverInformationService }

func (replayDriverStub) CheckAndInsertIdempotency(string, *domain.DriverInformation, string) error {
	return reliability.ErrReplay
}
func TestSharedDriverReplayPreservesConflictStatus(t *testing.T) {
	gin.SetMode(gin.TestMode)
	r := gin.New()
	r.Use(func(c *gin.Context) { c.Set("roles", []string{"TRAFFIC_POLICE"}); c.Next() })
	h := NewDriverInformationController(replayDriverStub{}, nil)
	r.POST("/api/drivers", h.CreateDriver)
	req := httptest.NewRequest("POST", "/api/drivers", strings.NewReader(`{"name":"synthetic"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Idempotency-Key", "key")
	res := httptest.NewRecorder()
	r.ServeHTTP(res, req)
	if res.Code != 409 {
		t.Fatalf("successful replay status=%d body=%s", res.Code, res.Body.String())
	}
}

func TestLocalTimeSchemasCoverExistingAliases(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, tc := range []struct{ path, key string }{{"/api/logs/login", "loginTime"}, {"/api/system/logs", "operationTime"}, {"/api/system/backup", "backupTime"}, {"/api/appeals/reviews/1", "reviewTime"}} {
		r := gin.New()
		r.Use(FlexibleLocalTimeBody())
		r.POST(tc.path, func(c *gin.Context) { raw, _ := io.ReadAll(c.Request.Body); c.Data(200, "application/json", raw) })
		body := `{"` + tc.key + `":"2026-12-01T10:00:00"}`
		req := httptest.NewRequest("POST", tc.path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		res := httptest.NewRecorder()
		r.ServeHTTP(res, req)
		if !strings.Contains(res.Body.String(), "+08:00") {
			t.Errorf("%s local time unchanged: %s", tc.path, res.Body.String())
		}
	}
}
