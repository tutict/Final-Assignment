package handler

import (
	"final_assignment_backend_go/project/internal/domain"
	"github.com/gin-gonic/gin"
	"net/http/httptest"
	"strings"
	"testing"
)

type paymentProfileFixture struct{}

func (paymentProfileFixture) GetCurrentUserProfile(string, ...uint64) (map[string]any, error) {
	return map[string]any{"driverId": int64(1)}, nil
}

type paymentFineFixture struct{ owner int }

func (s paymentFineFixture) GetFineByID(string) (*domain.FineInformation, error) {
	return &domain.FineInformation{FineID: 5, DriverID: &s.owner}, nil
}

func TestDriverPaymentCannotAttachAnotherDriversFine(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, tc := range []struct{ owner, want int }{{1, 201}, {2, 403}} {
		svc := &auditPaymentStub{}
		r := gin.New()
		r.Use(func(c *gin.Context) { c.Set("username", "audit-user"); c.Set("roles", []string{"USER"}); c.Next() })
		NewPaymentRecordController(svc, paymentProfileFixture{}).WithFines(paymentFineFixture{owner: tc.owner}).RegisterRoutes(r.Group("/api"))
		req := httptest.NewRequest("POST", "/api/payments/driver/1", strings.NewReader(`{"fineId":5,"driverId":999,"paymentAmount":0}`))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Idempotency-Key", "synthetic")
		res := httptest.NewRecorder()
		r.ServeHTTP(res, req)
		if res.Code != tc.want {
			t.Fatalf("fine owner %d status=%d want=%d", tc.owner, res.Code, tc.want)
		}
		if tc.want == 403 && svc.calls != 0 {
			t.Fatal("unauthorized fine reached payment mutation")
		}
	}
}

func TestFinancePaymentRoutesRemainAvailable(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, role := range []string{"FINANCE", "ADMIN", "SUPER_ADMIN"} {
		r := gin.New()
		r.Use(func(c *gin.Context) { c.Set("roles", []string{role}); c.Next() })
		NewPaymentRecordController(&auditPaymentStub{}, nil).RegisterRoutes(r.Group("/api"))
		res := httptest.NewRecorder()
		r.ServeHTTP(res, httptest.NewRequest("GET", "/api/payments", nil))
		if res.Code != 200 {
			t.Fatalf("%s payments status=%d", role, res.Code)
		}
	}
}
