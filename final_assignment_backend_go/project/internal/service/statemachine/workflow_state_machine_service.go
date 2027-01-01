package statemachine

import (
	"errors"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/appeal"
	"final_assignment_backend_go/project/internal/service/offense"
	paymentsvc "final_assignment_backend_go/project/internal/service/payment"

	"strings"

	"final_assignment_backend_go/project/internal/domain"

	"gorm.io/gorm"
)

// 违法记录处理状态（对齐 Spring OffenseProcessState 的 code 值）。
const (
	OffenseStateUnprocessed    = "Unprocessed"
	OffenseStateProcessing     = "Processing"
	OffenseStateProcessed      = "Processed"
	OffenseStateAppealing      = "Appealing"
	OffenseStateAppealApproved = "Appeal_Approved"
	OffenseStateAppealRejected = "Appeal_Rejected"
	OffenseStateCancelled      = "Cancelled"
)

// 支付状态（对齐 Spring PaymentState 的 code 值）。
const (
	PaymentStateUnpaid  = "Unpaid"
	PaymentStatePartial = "Partial"
	PaymentStatePaid    = "Paid"
	PaymentStateOverdue = "Overdue"
	PaymentStateWaived  = "Waived"
)

// 申诉处理状态（对齐 Spring AppealProcessState 的 code 值）。
const (
	AppealStateUnprocessed = "Unprocessed"
	AppealStateUnderReview = "Under_Review"
	AppealStateApproved    = "Approved"
	AppealStateRejected    = "Rejected"
	AppealStateWithdrawn   = "Withdrawn"
)

type stateTransition struct {
	from  string
	event string
	to    string
}

// 违法记录状态机（对齐 OffenseProcessStateMachineConfig）。
var offenseTransitions = []stateTransition{
	{OffenseStateUnprocessed, "START_PROCESSING", OffenseStateProcessing},
	{OffenseStateProcessing, "COMPLETE_PROCESSING", OffenseStateProcessed},
	{OffenseStateProcessed, "SUBMIT_APPEAL", OffenseStateAppealing},
	{OffenseStateAppealing, "APPROVE_APPEAL", OffenseStateAppealApproved},
	{OffenseStateAppealing, "REJECT_APPEAL", OffenseStateAppealRejected},
	{OffenseStateAppealing, "WITHDRAW_APPEAL", OffenseStateProcessed},
	{OffenseStateUnprocessed, "CANCEL", OffenseStateCancelled},
	{OffenseStateProcessing, "CANCEL", OffenseStateCancelled},
	{OffenseStateProcessed, "CANCEL", OffenseStateCancelled},
	{OffenseStateAppealing, "CANCEL", OffenseStateCancelled},
	{OffenseStateAppealApproved, "CANCEL", OffenseStateCancelled},
	{OffenseStateAppealRejected, "CANCEL", OffenseStateCancelled},
}

var (
	// ErrWorkflowTransitionRejected 表示状态机拒绝了该事件（HTTP 409 WORKFLOW_CONFLICT）。
	ErrWorkflowTransitionRejected = appeal.ErrTransitionRejected
	// ErrWorkflowRecordNotFound 表示工作流目标记录不存在（HTTP 404）。
	ErrWorkflowRecordNotFound = appeal.ErrRecordNotFound
)

// WorkflowService 提供基于状态机的业务流程控制，对齐 Spring 的
// com.tutict.finalassignmentbackend.service.statemachine.StateMachineService
// 与 WorkflowController 的组合行为。
type WorkflowService struct {
	db       *gorm.DB
	offenses *offense.OffenseInformationService
	payments *paymentsvc.PaymentRecordService
}

func NewWorkflowService(db *gorm.DB, offenses *offense.OffenseInformationService, payments *paymentsvc.PaymentRecordService) *WorkflowService {
	return &WorkflowService{db: db, offenses: offenses, payments: payments}
}

// transitionState 计算状态机的目标状态，事件被拒绝时返回当前状态。
func transitionState(transitions []stateTransition, current string, event string) (string, bool) {
	event = strings.ToUpper(strings.TrimSpace(event))
	for _, transition := range transitions {
		if transition.from == current && transition.event == event {
			return transition.to, true
		}
	}
	return current, false
}

// ResolveOffenseState 对齐 OffenseProcessState.fromCode，未知状态回退 Unprocessed。
func ResolveOffenseState(code string) string {
	code = strings.TrimSpace(code)
	if strings.EqualFold(code, "Pending") {
		return OffenseStateUnprocessed
	}
	for _, state := range []string{
		OffenseStateUnprocessed, OffenseStateProcessing, OffenseStateProcessed,
		OffenseStateAppealing, OffenseStateAppealApproved, OffenseStateAppealRejected,
		OffenseStateCancelled,
	} {
		if strings.EqualFold(code, state) {
			return state
		}
	}
	return OffenseStateUnprocessed
}

// ResolvePaymentState 对齐 PaymentState.fromCode，未知状态回退 Unpaid。
func ResolvePaymentState(code string) string {
	code = strings.TrimSpace(code)
	for _, state := range []string{PaymentStateUnpaid, PaymentStatePartial, PaymentStatePaid, PaymentStateOverdue, PaymentStateWaived} {
		if strings.EqualFold(code, state) {
			return state
		}
	}
	return PaymentStateUnpaid
}

// ResolveAppealState 对齐 AppealProcessState.fromCode，未知状态回退 Unprocessed。
func ResolveAppealState(code string) string {
	code = strings.TrimSpace(code)
	for _, state := range []string{AppealStateUnprocessed, AppealStateUnderReview, AppealStateApproved, AppealStateRejected, AppealStateWithdrawn} {
		if strings.EqualFold(code, state) {
			return state
		}
	}
	return AppealStateUnprocessed
}

// IsKnownOffenseEvent 校验事件是否属于违法处理状态机。
func IsKnownOffenseEvent(event string) bool {
	return knownEvent(offenseTransitions, event)
}

// IsKnownPaymentEvent 校验事件是否属于支付状态机。
func IsKnownPaymentEvent(event string) bool { return paymentsvc.KnownEvent(event) }

// IsKnownAppealEvent 校验事件是否属于申诉处理状态机。
func IsKnownAppealEvent(event string) bool { return appeal.KnownEvent(event) }
func knownEvent(transitions []stateTransition, event string) bool {
	event = strings.ToUpper(strings.TrimSpace(event))
	for _, transition := range transitions {
		if transition.event == event {
			return true
		}
	}
	return false
}

// TriggerOffenseEvent 触发违法记录状态事件并持久化新状态。
func (s *WorkflowService) TriggerOffenseEvent(offenseID int64, event string) (*domain.OffenseInformation, error) {
	var item *domain.OffenseInformation
	err := s.db.Transaction(func(tx *gorm.DB) error {
		var err error
		item, err = s.offenses.WithDB(tx).GetOffenseByID(int(offenseID))
		if err != nil {
			if errors.Is(err, gorm.ErrRecordNotFound) {
				return ErrWorkflowRecordNotFound
			}
			return err
		}
		next, ok := transitionState(offenseTransitions, ResolveOffenseState(item.ProcessStatus), event)
		if !ok {
			return ErrWorkflowTransitionRejected
		}
		query := tx.Model(&domain.OffenseInformation{}).Where("offense_id = ? AND process_status = ?", offenseID, item.ProcessStatus)
		if item.UpdatedAt != nil {
			query = query.Where("updated_at = ?", *item.UpdatedAt)
		}
		result := query.Update("process_status", next)
		if result.Error != nil {
			return result.Error
		}
		if result.RowsAffected != 1 {
			return ErrWorkflowTransitionRejected
		}
		item.ProcessStatus = next
		return nil
	})
	if err != nil {
		return nil, err
	}
	return item, nil
}

// TriggerPaymentEvent 触发支付状态事件并按乐观锁持久化新状态。
func (s *WorkflowService) TriggerPaymentEvent(paymentID int64, event, key string) (*domain.PaymentRecord, error) {
	item, err := s.payments.TriggerEvent(paymentID, event, key)
	if errors.Is(err, paymentsvc.ErrPaymentNotFound) {
		return nil, ErrWorkflowRecordNotFound
	}
	if errors.Is(err, paymentsvc.ErrPaymentOptimisticLock) {
		return nil, ErrWorkflowTransitionRejected
	}
	return item, err
}

// TriggerAppealEvent 触发申诉状态事件并持久化新状态。
func (s *WorkflowService) TriggerAppealEvent(appealID int64, event, key, reason string) (*domain.AppealManagement, error) {
	return appeal.NewAppealManagementService(repo.NewAppealManagementRepo(s.db)).TriggerEvent(appealID, event, key, reason)
}

func appealStatusUpdates(next, reason string) map[string]any {
	return appeal.StatusUpdates(next, reason)
}
