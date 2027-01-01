package handler

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/gin-gonic/gin"
)

func TestPaymentHTTPRequiresAmountButAllowsExplicitZero(t *testing.T) {
	for _, method := range []string{http.MethodPost, http.MethodPut, "DRIVER"} {
		for _, tc := range []struct {
			name, field string
			allowed     bool
		}{
			{"missing", "", false}, {"null", `,"paymentAmount":null`, false}, {"zero", `,"paymentAmount":0`, true},
		} {
			t.Run(method+"/"+tc.name, func(t *testing.T) {
				svc := &auditPaymentStub{}
				controller := NewPaymentRecordController(svc, paymentProfileFixture{}).WithFines(paymentFineFixture{owner: 1})
				router := gin.New()
				router.Use(func(c *gin.Context) { c.Set("username", "amount-owner"); c.Set("roles", []string{"USER"}); c.Next() })
				router.POST("/payments/99", controller.createPayment)
				router.PUT("/payments/:paymentId", controller.updatePayment)
				router.POST("/payments/driver/:driverId", controller.createDriverPayment)
				body := `{"fineId":1,"paymentMethod":"Cash","payerName":"QA"` + tc.field + `}`
				verb, path := method, "/payments/99"
				if method == "DRIVER" {
					verb, path = http.MethodPost, "/payments/driver/1"
				}
				request := httptest.NewRequest(verb, path, strings.NewReader(body))
				request.Header.Set("Content-Type", "application/json")
				request.Header.Set("Idempotency-Key", "amount-presence")
				response := httptest.NewRecorder()
				router.ServeHTTP(response, request)
				if !tc.allowed {
					if response.Code != http.StatusBadRequest || svc.calls != 0 {
						t.Fatalf("missing amount reached mutation: HTTP %d calls %d", response.Code, svc.calls)
					}
				} else if response.Code != http.StatusCreated && response.Code != http.StatusOK || svc.calls != 1 {
					t.Fatalf("explicit zero rejected: HTTP %d calls %d", response.Code, svc.calls)
				}
			})
		}
	}
}
