package payment

import (
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"gorm.io/gorm"
	"strings"
)

var transitions = []struct{ from, event, to string }{
	{"Unpaid", "PARTIAL_PAY", "Partial"}, {"Partial", "CONTINUE_PAYMENT", "Paid"}, {"Unpaid", "COMPLETE_PAYMENT", "Paid"},
	{"Unpaid", "MARK_OVERDUE", "Overdue"}, {"Partial", "MARK_OVERDUE", "Overdue"}, {"Overdue", "COMPLETE_PAYMENT", "Paid"},
	{"Unpaid", "WAIVE_FINE", "Waived"}, {"Partial", "WAIVE_FINE", "Waived"}, {"Overdue", "WAIVE_FINE", "Waived"}, {"Paid", "WAIVE_FINE", "Waived"},
}

func KnownEvent(event string) bool {
	event = strings.ToUpper(strings.TrimSpace(event))
	for _, t := range transitions {
		if t.event == event {
			return true
		}
	}
	return false
}
func (s *PaymentRecordService) TriggerEvent(id int64, event, key string) (*domain.PaymentRecord, error) {
	event = strings.ToUpper(strings.TrimSpace(event))
	var item *domain.PaymentRecord
	err := reliability.Run(s.DB(), key, "PAYMENT_STATUS", "POST", fmt.Sprintf("/api/workflow/payments/%d/events/%s", id, event), reliability.Fingerprint(fmt.Sprintf("%d|%s", id, event)), func(tx *gorm.DB) (int64, error) {
		var err error
		item, err = findPayment(tx, id)
		if err != nil {
			return 0, err
		}
		fines, err := lockFines(tx, item.FineID)
		if err != nil {
			return 0, err
		}
		state := fines[item.FineID].PaymentStatus
		next := ""
		for _, t := range transitions {
			if strings.EqualFold(t.from, state) && t.event == event {
				next = t.to
				break
			}
		}
		if next == "" {
			return 0, ErrPaymentOptimisticLock
		}
		return id, s.updatePaymentStatusWithFines(tx, item, next, fines)
	})
	if err != nil {
		return nil, err
	}
	shared.EmitPayment(s.DB(), id)
	return item, nil
}
