package payment

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
	"math"
	"sort"
	"strings"
	"time"
)

func normalizeAttempt(raw string) (string, error) {
	switch strings.ToUpper(strings.TrimSpace(raw)) {
	case "", "PENDING", "UNPAID", "OVERDUE":
		return "Pending", nil
	case "PAID", "PARTIAL", "SUCCESS":
		return "Success", nil
	case "FAILED":
		return "Failed", nil
	case "REFUNDED":
		return "Refunded", nil
	case "CANCELLED":
		return "Cancelled", nil
	default:
		return "", errors.New("invalid payment attempt status")
	}
}

func cents(amount float64) (int64, error) {
	if math.IsNaN(amount) || math.IsInf(amount, 0) || amount < 0 || amount > 1e12 {
		return 0, errors.New("invalid payment amount")
	}
	value := math.Round(amount * 100)
	if math.Abs(amount*100-value) > 0.00001 {
		return 0, errors.New("amount must have at most two decimal places")
	}
	return int64(value), nil
}

func validatePayment(item *domain.PaymentRecord) error {
	if item.PaymentTime != nil {
		value := domain.AsLocalDateTime(*item.PaymentTime)
		item.PaymentTime = &value
	}
	if item.RefundTime != nil {
		value := domain.AsLocalDateTime(*item.RefundTime)
		item.RefundTime = &value
	}
	amount, err := cents(item.PaymentAmount)
	if err != nil {
		return err
	}
	refund, err := cents(item.RefundAmount)
	if err != nil {
		return err
	}
	if amount > 10000000 || refund > amount {
		return errors.New("payment must be between 0 and 100000 and refund cannot exceed payment")
	}
	status, err := normalizeAttempt(item.PaymentStatus)
	if err != nil {
		return err
	}
	item.PaymentStatus = status
	method, err := normalizePaymentMethod(item.PaymentMethod)
	if err != nil {
		return err
	}
	item.PaymentMethod = method
	return nil
}

func normalizePaymentMethod(raw string) (string, error) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "cash", "现金":
		return "Cash", nil
	case "bankcard", "银行卡":
		return "BankCard", nil
	case "alipay", "支付宝", "支付宝支付":
		return "Alipay", nil
	case "wechat", "微信", "微信支付":
		return "WeChat", nil
	case "banktransfer", "银行转账":
		return "BankTransfer", nil
	case "other", "其他":
		return "Other", nil
	default:
		return "", errors.New("不支持的缴费方式")
	}
}

func lockFines(db *gorm.DB, ids ...int64) (map[int64]domain.FineInformation, error) {
	sort.Slice(ids, func(i, j int) bool { return ids[i] < ids[j] })
	rows := map[int64]domain.FineInformation{}
	for _, id := range ids {
		if _, ok := rows[id]; ok {
			continue
		}
		var fine domain.FineInformation
		if id <= 0 {
			return nil, errors.New("fineId must be greater than zero")
		}
		if err := db.Clauses(clause.Locking{Strength: "UPDATE"}).First(&fine, "fine_id = ?", id).Error; err != nil {
			return nil, err
		}
		rows[id] = fine
	}
	return rows, nil
}

func reconcileFine(db *gorm.DB, id int64) error {
	fines, err := lockFines(db, id)
	if err != nil {
		return err
	}
	fine := fines[id]
	var attempts []domain.PaymentRecord
	if err := db.Clauses(clause.Locking{Strength: "UPDATE"}).Where("fine_id = ?", id).Find(&attempts).Error; err != nil {
		return err
	}
	paid := int64(0)
	for _, item := range attempts {
		status, err := normalizeAttempt(item.PaymentStatus)
		if err != nil {
			return err
		}
		if status != "Success" && status != "Refunded" {
			continue
		}
		amount, err := cents(item.PaymentAmount)
		if err != nil {
			return err
		}
		refund, err := cents(item.RefundAmount)
		if err != nil {
			return err
		}
		if refund > amount {
			return errors.New("stored refund exceeds payment")
		}
		if status == "Refunded" && refund == 0 {
			continue
		}
		paid += amount - refund
	}
	total, err := cents(fine.TotalAmount)
	if err != nil {
		return err
	}
	unpaid := total - paid
	if unpaid < 0 {
		unpaid = 0
	}
	status := "Unpaid"
	if strings.EqualFold(fine.PaymentStatus, "Waived") {
		status = "Waived"
		unpaid = 0
	} else if paid > 0 {
		if unpaid == 0 {
			status = "Paid"
		} else {
			status = "Partial"
		}
	}
	return db.Model(&fine).Updates(map[string]any{"paid_amount": float64(paid) / 100, "unpaid_amount": float64(unpaid) / 100, "payment_status": status, "updated_at": time.Now()}).Error
}
