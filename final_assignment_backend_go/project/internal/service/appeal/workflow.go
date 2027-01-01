package appeal

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"gorm.io/gorm"
	"strings"
	"time"
	"unicode/utf8"
)

var ErrTransitionRejected = errors.New("workflow transition rejected")
var ErrRecordNotFound = errors.New("workflow record not found")

var transitions = []struct{ from, event, to string }{
	{"Unprocessed", "START_REVIEW", "Under_Review"}, {"Under_Review", "APPROVE", "Approved"}, {"Under_Review", "REJECT", "Rejected"},
	{"Rejected", "REOPEN_REVIEW", "Under_Review"}, {"Unprocessed", "WITHDRAW", "Withdrawn"}, {"Under_Review", "WITHDRAW", "Withdrawn"},
}

func NormalizeState(raw string) (string, bool) {
	for _, state := range []string{"Unprocessed", "Under_Review", "Approved", "Rejected", "Withdrawn"} {
		if strings.EqualFold(strings.TrimSpace(raw), state) {
			return state, true
		}
	}
	return "", false
}

func KnownEvent(event string) bool {
	event = strings.ToUpper(strings.TrimSpace(event))
	for _, transition := range transitions {
		if transition.event == event {
			return true
		}
	}
	return false
}

func StatusUpdates(next, reason string) map[string]any {
	updates := map[string]any{"process_status": next}
	if next == "Rejected" && strings.TrimSpace(reason) != "" {
		updates["rejection_reason"] = strings.TrimSpace(reason)
	}
	return updates
}

func (s *AppealManagementService) TriggerEvent(id int64, event, key, reason string) (*domain.AppealManagement, error) {
	event = strings.ToUpper(strings.TrimSpace(event))
	reason = strings.TrimSpace(reason)
	if !KnownEvent(event) {
		return nil, ErrTransitionRejected
	}
	if utf8.RuneCountInString(reason) > 500 {
		return nil, errors.New("驳回原因不能超过500字")
	}
	if event != "REJECT" {
		reason = ""
	}
	fingerprint, err := reliability.PayloadFingerprint(struct {
		ID            int64
		Event, Reason string
	}{id, event, reason})
	if err != nil {
		return nil, err
	}
	var item domain.AppealManagement
	err = reliability.Run(s.DB(), key, "APPEAL_STATUS", "POST", fmt.Sprintf("/api/workflow/appeals/%d/events/%s", id, event), fingerprint, func(tx *gorm.DB) (int64, error) {
		if err := tx.First(&item, "appeal_id = ?", id).Error; err != nil {
			if errors.Is(err, gorm.ErrRecordNotFound) {
				return 0, ErrRecordNotFound
			}
			return 0, err
		}
		current, valid := NormalizeState(item.ProcessStatus)
		if !valid {
			return 0, ErrTransitionRejected
		}
		next := ""
		for _, transition := range transitions {
			if transition.from == current && transition.event == event {
				next = transition.to
				break
			}
		}
		if next == "" {
			return 0, ErrTransitionRejected
		}
		updates := StatusUpdates(next, reason)
		now := time.Now()
		updates["updated_at"] = now
		query := tx.Model(&domain.AppealManagement{}).Where("appeal_id = ? AND process_status = ?", id, item.ProcessStatus)
		if item.UpdatedAt != nil {
			query = query.Where("updated_at = ?", *item.UpdatedAt)
		}
		result := query.Updates(updates)
		if result.Error != nil {
			return 0, result.Error
		}
		if result.RowsAffected != 1 {
			return 0, ErrTransitionRejected
		}
		item.ProcessStatus = next
		item.UpdatedAt = &now
		if value, ok := updates["rejection_reason"].(string); ok {
			item.RejectionReason = value
		}
		return id, syncOffense(tx, &item)
	})
	if err != nil {
		return nil, err
	}
	shared.EmitAppeal(s.DB(), item.AppealID)
	return &item, nil
}
