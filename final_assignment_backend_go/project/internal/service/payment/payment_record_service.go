package payment

import (
	"errors"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"

	"gorm.io/gorm"
)

var (
	// ErrPaymentDuplicate 对齐 Spring 的 PaymentDuplicateRequestException（HTTP 208）。
	ErrPaymentDuplicate = errors.New("duplicate payment request detected")
	// ErrPaymentOptimisticLock 对齐 Spring 的 PaymentOptimisticLockException（HTTP 409）。
	ErrPaymentOptimisticLock = errors.New("payment record was updated concurrently")
	// ErrPaymentNotFound 表示支付记录不存在（HTTP 404）。
	ErrPaymentNotFound = errors.New("payment record not found")
)

// PaymentRecordService 提供支付记录的业务逻辑，对齐 Spring 的
// com.tutict.finalassignmentbackend.service.payment.PaymentRecordService。
type PaymentRecordService struct {
	repo *repo.PaymentRecordRepo
}

func NewPaymentRecordService(paymentRepo *repo.PaymentRecordRepo) *PaymentRecordService {
	return &PaymentRecordService{repo: paymentRepo}
}

func (s *PaymentRecordService) DB() *gorm.DB { return s.repo.DB() }

// CheckAndInsertIdempotency 幂等检查 + 落库，沿用 Go 后端统一的幂等账本。
func (s *PaymentRecordService) CheckAndInsertIdempotency(key string, payment *domain.PaymentRecord, operation string) error {
	fingerprint, err := reliability.PayloadFingerprint(payment)
	if err != nil {
		return err
	}
	method, path := "POST", "/api/payments"
	if !strings.EqualFold(operation, "create") {
		method = "PUT"
		path = fmt.Sprintf("/api/payments/%d", payment.PaymentID)
	}
	err = reliability.Run(s.DB(), key, "PAYMENT_"+strings.ToUpper(operation), method, path, fingerprint, func(tx *gorm.DB) (int64, error) {
		var err error
		if strings.EqualFold(operation, "create") {
			err = createPayment(tx, payment)
		} else {
			err = updatePayment(tx, payment)
		}
		return payment.PaymentID, err
	})
	if errors.Is(err, reliability.ErrReplay) {
		return ErrPaymentDuplicate
	}
	if err == nil && strings.EqualFold(operation, "create") {
		publishAfterCommit(strings.TrimSpace(key), payment)
	}
	return err
}

// CreatePayment 创建支付记录，缺省补齐支付状态与时间戳。
func (s *PaymentRecordService) CreatePayment(payment *domain.PaymentRecord) error {
	return createPayment(s.DB(), payment)
}

func createPayment(db *gorm.DB, payment *domain.PaymentRecord) error {
	if payment == nil {
		return errors.New("payment record must not be null")
	}
	if payment.FineID <= 0 {
		return errors.New("fineId must be greater than zero")
	}
	if strings.TrimSpace(payment.PaymentMethod) == "" {
		return errors.New("paymentMethod must not be blank")
	}
	if strings.TrimSpace(payment.PayerName) == "" {
		return errors.New("payerName must not be blank")
	}
	now := time.Now()
	if payment.PaymentTime == nil {
		payment.PaymentTime = &now
	}
	if strings.TrimSpace(payment.PaymentStatus) == "" {
		payment.PaymentStatus = "Pending"
	}
	query := reliability.Ledger(db)
	var omitted []string
	if strings.TrimSpace(payment.TransactionID) == "" {
		omitted = append(omitted, "TransactionID")
	}
	if payment.Version == nil {
		omitted = append(omitted, "Version")
	}
	if len(omitted) > 0 {
		query = query.Omit(omitted...)
	}
	return query.Create(payment).Error
}

// UpdatePayment 按主键乐观锁更新（对齐 MyBatis-Plus @Version 行为）。
func (s *PaymentRecordService) UpdatePayment(payment *domain.PaymentRecord) error {
	return updatePayment(s.DB(), payment)
}

func updatePayment(db *gorm.DB, payment *domain.PaymentRecord) error {
	if payment == nil || payment.PaymentID <= 0 {
		return errors.New("payment ID must be greater than zero")
	}
	query := reliability.Ledger(db).Model(&domain.PaymentRecord{}).
		Where("payment_id = ?", payment.PaymentID)
	if payment.Version != nil {
		query = query.Where("version = ?", *payment.Version)
	}
	updates := map[string]any{
		"fine_id":         payment.FineID,
		"driver_id":       payment.DriverID,
		"payment_number":  payment.PaymentNumber,
		"payment_amount":  payment.PaymentAmount,
		"payment_method":  payment.PaymentMethod,
		"payment_time":    payment.PaymentTime,
		"payment_channel": payment.PaymentChannel,
		"payer_name":      payment.PayerName,
		"payer_id_card":   payment.PayerIDCard,
		"payer_contact":   payment.PayerContact,
		"bank_name":       payment.BankName,
		"bank_account":    payment.BankAccount,
		"receipt_number":  payment.ReceiptNumber,
		"receipt_url":     payment.ReceiptURL,
		"payment_status":  payment.PaymentStatus,
		"refund_amount":   payment.RefundAmount,
		"refund_time":     payment.RefundTime,
		"updated_at":      time.Now(),
		"remarks":         payment.Remarks,
	}
	if payment.Version != nil {
		updates["version"] = gorm.Expr("version + 1")
	}
	if strings.TrimSpace(payment.TransactionID) != "" {
		updates["transaction_id"] = payment.TransactionID
	}
	result := query.Updates(updates)
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected == 0 {
		if _, err := findPayment(db, payment.PaymentID); err != nil {
			return ErrPaymentNotFound
		}
		if payment.Version == nil {
			return nil
		}
		return ErrPaymentOptimisticLock
	}
	return nil
}

// UpdatePaymentStatus 按状态机目标状态更新支付状态，带乐观锁守卫。
func (s *PaymentRecordService) UpdatePaymentStatus(paymentID int64, status string, key string) (*domain.PaymentRecord, error) {
	var payment *domain.PaymentRecord
	err := reliability.Run(s.DB(), key, "PAYMENT_STATUS", "PUT", fmt.Sprintf("/api/payments/%d/status", paymentID), reliability.Fingerprint(fmt.Sprintf("status|%d|%s", paymentID, status)), func(tx *gorm.DB) (int64, error) {
		var err error
		payment, err = findPayment(tx, paymentID)
		if err != nil {
			return 0, err
		}
		return paymentID, s.UpdatePaymentStatusTx(tx, payment, status)
	})
	if errors.Is(err, reliability.ErrReplay) {
		return nil, ErrPaymentDuplicate
	}
	if err != nil {
		return nil, err
	}
	return payment, nil
}

// UpdatePaymentStatusFields 仅执行状态字段的乐观锁更新（工作流复用）。
func (s *PaymentRecordService) UpdatePaymentStatusFields(paymentID int64, status string) error {
	db := reliability.Ledger(s.DB())
	payment, err := findPayment(db, paymentID)
	if err != nil {
		return err
	}
	return s.UpdatePaymentStatusTx(db, payment, status)
}

func (s *PaymentRecordService) UpdatePaymentStatusTx(db *gorm.DB, payment *domain.PaymentRecord, status string) error {
	if status != "" && payment.PaymentStatus == status {
		return ErrPaymentOptimisticLock
	}
	current := recordedVersion(payment.Version)
	now := time.Now()
	query := db.Model(&domain.PaymentRecord{}).Where("payment_id = ? AND payment_status = ?", payment.PaymentID, payment.PaymentStatus)
	if payment.Version == nil {
		query = query.Where("version IS NULL")
	} else {
		query = query.Where("version = ?", current)
	}
	result := query.Updates(map[string]any{"payment_status": status, "version": current + 1, "updated_at": now})
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected != 1 {
		return ErrPaymentOptimisticLock
	}
	version := current + 1
	payment.Version = &version
	payment.PaymentStatus = status
	payment.UpdatedAt = &now
	return nil
}

func recordedVersion(version *int) int {
	if version == nil {
		return 0
	}
	return *version
}

// DeletePayment 删除支付记录（软删除）。
func (s *PaymentRecordService) DeletePayment(paymentID int64) error {
	result := s.DB().Where("payment_id = ?", paymentID).Delete(&domain.PaymentRecord{})
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected == 0 {
		return ErrPaymentNotFound
	}
	return nil
}

func findPayment(db *gorm.DB, paymentID int64) (*domain.PaymentRecord, error) {
	var payment domain.PaymentRecord
	err := db.Where("payment_id = ?", paymentID).First(&payment).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return nil, ErrPaymentNotFound
	}
	if err != nil {
		return nil, err
	}
	return &payment, nil
}

// FindByID 按主键查询支付记录。
func (s *PaymentRecordService) FindByID(paymentID int64) (*domain.PaymentRecord, error) {
	var payment domain.PaymentRecord
	err := s.DB().Where("payment_id = ?", paymentID).First(&payment).Error
	if err != nil {
		return nil, err
	}
	return &payment, nil
}

// GetAllPayments 查询全部支付记录。
func (s *PaymentRecordService) GetAllPayments() ([]domain.PaymentRecord, error) {
	return s.repo.FindAll()
}

// FindByFineID 按罚款记录分页查询支付记录。
func (s *PaymentRecordService) FindByFineID(fineID int64, page int, size int) ([]domain.PaymentRecord, error) {
	offset, limit := shared.PageBounds(page, size)
	var payments []domain.PaymentRecord
	err := s.DB().Where("fine_id = ?", fineID).
		Order("payment_id DESC").Offset(offset).Limit(limit).Find(&payments).Error
	return payments, err
}

// FindByDriverID 按驾驶员分页查询支付记录。
func (s *PaymentRecordService) FindByDriverID(driverID int64, page int, size int) ([]domain.PaymentRecord, error) {
	offset, limit := shared.PageBounds(page, size)
	var payments []domain.PaymentRecord
	err := s.DB().Where("driver_id = ?", driverID).
		Order("payment_id DESC").Offset(offset).Limit(limit).Find(&payments).Error
	return payments, err
}

// SearchByPayerIDCard 按缴款人身份证搜索。
func (s *PaymentRecordService) SearchByPayerIDCard(idCard string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payer_id_card LIKE ?", shared.Like(idCard)), page, size)
}

// SearchByPaymentStatus 按支付状态搜索。
func (s *PaymentRecordService) SearchByPaymentStatus(status string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payment_status = ?", strings.TrimSpace(status)), page, size)
}

// SearchByTransactionID 按交易流水号搜索。
func (s *PaymentRecordService) SearchByTransactionID(transactionID string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("transaction_id LIKE ?", shared.Like(transactionID)), page, size)
}

// SearchByPaymentNumber 按支付流水号搜索。
func (s *PaymentRecordService) SearchByPaymentNumber(paymentNumber string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payment_number LIKE ?", shared.Like(paymentNumber)), page, size)
}

// SearchByPayerName 按缴款人姓名搜索。
func (s *PaymentRecordService) SearchByPayerName(payerName string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payer_name LIKE ?", shared.Like(payerName)), page, size)
}

// SearchByPaymentMethod 按支付方式搜索。
func (s *PaymentRecordService) SearchByPaymentMethod(method string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payment_method = ?", strings.TrimSpace(method)), page, size)
}

// SearchByPaymentChannel 按支付渠道搜索。
func (s *PaymentRecordService) SearchByPaymentChannel(channel string, page int, size int) ([]domain.PaymentRecord, error) {
	return s.paymentPage(s.DB().Where("payment_channel = ?", strings.TrimSpace(channel)), page, size)
}

// SearchByPaymentTimeRange 按支付时间范围搜索，支持日期与日期时间两种格式。
func (s *PaymentRecordService) SearchByPaymentTimeRange(startTime string, endTime string, page int, size int) ([]domain.PaymentRecord, error) {
	start, err := parseFlexibleDateTime(startTime)
	if err != nil {
		return nil, err
	}
	end, err := parseFlexibleDateTime(endTime)
	if err != nil {
		return nil, err
	}
	return s.paymentPage(s.DB().Where("payment_time BETWEEN ? AND ?", start, end), page, size)
}

func (s *PaymentRecordService) paymentPage(query *gorm.DB, page int, size int) ([]domain.PaymentRecord, error) {
	offset, limit := shared.PageBounds(page, size)
	var payments []domain.PaymentRecord
	err := query.Order("payment_id DESC").Offset(offset).Limit(limit).Find(&payments).Error
	return payments, err
}

// parseFlexibleDateTime 支持 yyyy-MM-dd 与 yyyy-MM-dd HH:mm[:ss] 及 ISO T 分隔。
func parseFlexibleDateTime(value string) (time.Time, error) {
	value = strings.TrimSpace(value)
	formats := []string{
		"2006-01-02 15:04:05",
		"2006-01-02T15:04:05",
		"2006-01-02T15:04:05Z07:00",
		"2006-01-02",
	}
	for _, format := range formats {
		if parsed, err := time.Parse(format, value); err == nil {
			return parsed, nil
		}
	}
	return time.Time{}, errors.New("invalid datetime: " + value)
}
