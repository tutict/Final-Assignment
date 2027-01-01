package payment

import (
	"final_assignment_backend_go/project/internal/domain"
	"testing"
)

func TestPaymentInputMatchesSpringRangeAndMethod(t *testing.T) {
	zero := domain.PaymentRecord{PaymentAmount: 0, PaymentMethod: "现金"}
	if err := validatePayment(&zero); err != nil {
		t.Fatalf("Spring permits zero amount: %v", err)
	}
	if zero.PaymentMethod != "Cash" {
		t.Fatalf("method=%s", zero.PaymentMethod)
	}
	tooLarge := domain.PaymentRecord{PaymentAmount: 100000.01, PaymentMethod: "Cash"}
	if err := validatePayment(&tooLarge); err == nil {
		t.Fatal("Spring maximum was not enforced")
	}
}
