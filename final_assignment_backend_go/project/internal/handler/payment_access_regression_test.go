package handler

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"testing"

	"final_assignment_backend_go/project/internal/domain"
	"github.com/gin-gonic/gin"
)

type auditPaymentStub struct {
	PaymentService
	calls int
}

func (s *auditPaymentStub) GetAllPayments() ([]domain.PaymentRecord, error) {
	s.calls++
	return []domain.PaymentRecord{{PaymentID: 99, PayerName: "another user"}}, nil
}
func (s *auditPaymentStub) FindByID(int64) (*domain.PaymentRecord, error) {
	s.calls++
	return &domain.PaymentRecord{PaymentID: 99, PayerName: "another user"}, nil
}
func (s *auditPaymentStub) DeletePayment(int64) error { s.calls++; return nil }
func (s *auditPaymentStub) CheckAndInsertIdempotency(_ string, p *domain.PaymentRecord, _ string) error {
	s.calls++
	p.PaymentID = 99
	return nil
}
func (s *auditPaymentStub) UpdatePaymentStatus(int64, string, string) (*domain.PaymentRecord, error) {
	s.calls++
	return &domain.PaymentRecord{PaymentID: 99}, nil
}

func TestAuditPaymentGenericRoutesRejectOrdinaryUser(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, tc := range []struct{ method, path, body string }{
		{"GET", "/api/payments", ""},
		{"GET", "/api/payments/99", ""},
		{"DELETE", "/api/payments/99", ""},
		{"POST", "/api/payments", `{}`},
		{"PUT", "/api/payments/99", `{}`},
		{"PUT", "/api/payments/99/status/Paid", ""},
	} {
		t.Run(tc.method+tc.path, func(t *testing.T) {
			svc := &auditPaymentStub{}
			r := gin.New()
			r.Use(func(c *gin.Context) { c.Set("username", "ordinary-user"); c.Set("roles", []string{"USER"}); c.Next() }, AccessPolicy())
			NewPaymentRecordController(svc, nil).RegisterRoutes(r.Group("/api"))
			req := httptest.NewRequest(tc.method, tc.path, bytes.NewBufferString(tc.body))
			req.Header.Set("Content-Type", "application/json")
			req.Header.Set("Idempotency-Key", "audit-synthetic-key")
			res := httptest.NewRecorder()
			r.ServeHTTP(res, req)
			if res.Code != http.StatusForbidden || svc.calls != 0 {
				t.Errorf("ordinary USER reached payment service: status=%d calls=%d", res.Code, svc.calls)
			}
		})
	}
}
