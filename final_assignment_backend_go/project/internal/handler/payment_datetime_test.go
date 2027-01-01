package handler

import (
	"encoding/json"
	"final_assignment_backend_go/project/internal/domain"
	"strings"
	"testing"
	"time"
)

func TestPaymentHTTPAdapterUsesLocalDateTime(t *testing.T) {
	wall := time.Date(2026, 12, 31, 9, 30, 0, 0, time.UTC)
	body, err := json.Marshal(paymentResponse(&domain.PaymentRecord{PaymentTime: &wall, RefundTime: &wall}))
	if err != nil {
		t.Fatal(err)
	}
	if strings.Count(string(body), `"2026-12-31T09:30:00"`) != 2 {
		t.Fatalf("HTTP times bypassed adapter: %s", body)
	}
}
