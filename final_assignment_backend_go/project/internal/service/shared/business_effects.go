package shared

import (
	"final_assignment_backend_go/project/internal/realtime"
	"gorm.io/gorm"
	"log"
	"time"
)

// These functions run only after their command's transaction has committed.
// Recipient identity and status come from persisted records, never request data.
func EmitPayment(db *gorm.DB, id int64) {
	var row struct {
		PaymentStatus, SettlementStatus string
		AccountID                       uint64
		PaymentID, FineID               int64
		UpdatedAt                       *time.Time
	}
	err := db.Table("payment_record p").Select("u.user_id AS account_id,p.payment_id,p.fine_id,p.payment_status,f.payment_status AS settlement_status,p.updated_at").
		Joins("JOIN fine_record f ON f.fine_id = p.fine_id AND f.deleted_at IS NULL").
		Joins("JOIN driver_information d ON d.driver_id = f.driver_id AND d.deleted_at IS NULL").
		Joins("JOIN sys_user u ON u.user_id = d.auth_user_id AND u.deleted_at IS NULL").Where("p.payment_id = ?", id).Take(&row).Error
	if err != nil {
		if err != gorm.ErrRecordNotFound {
			log.Printf("payment effect lookup failed: %v", err)
		}
		return
	}
	if err := realtime.Default.Publish(row.AccountID, map[string]any{"type": "PAYMENT_STATUS_CHANGED", "paymentId": row.PaymentID, "fineId": row.FineID, "newStatus": row.PaymentStatus, "settlementStatus": row.SettlementStatus, "updatedAt": row.UpdatedAt}); err != nil {
		log.Printf("payment effect failed: %v", err)
	}
}

// A moved payment changes the old fine without leaving payment data in its scope.
func EmitFineSettlement(db *gorm.DB, id int64) {
	var row struct {
		SettlementStatus string
		AccountID        uint64
		FineID           int64
		UpdatedAt        *time.Time
	}
	err := db.Table("fine_record f").Select("u.user_id AS account_id,f.fine_id,f.payment_status AS settlement_status,f.updated_at").
		Joins("JOIN driver_information d ON d.driver_id = f.driver_id AND d.deleted_at IS NULL").
		Joins("JOIN sys_user u ON u.user_id = d.auth_user_id AND u.deleted_at IS NULL").
		Where("f.fine_id = ? AND f.deleted_at IS NULL", id).Take(&row).Error
	if err != nil {
		if err != gorm.ErrRecordNotFound {
			log.Printf("fine effect lookup failed: %v", err)
		}
		return
	}
	if err := realtime.Default.Publish(row.AccountID, map[string]any{"type": "PAYMENT_STATUS_CHANGED", "fineId": row.FineID, "newStatus": row.SettlementStatus, "settlementStatus": row.SettlementStatus, "updatedAt": row.UpdatedAt}); err != nil {
		log.Printf("fine effect failed: %v", err)
	}
}

func EmitAppeal(db *gorm.DB, id int) {
	var row struct {
		ProcessStatus string
		AccountID     uint64
		AppealID      int
		UpdatedAt     *time.Time
	}
	err := db.Table("appeal_record a").Select("u.user_id AS account_id,a.appeal_id,a.process_status,a.updated_at").Joins("JOIN driver_information d ON d.driver_id = a.driver_id AND d.deleted_at IS NULL").Joins("JOIN sys_user u ON u.user_id = d.auth_user_id AND u.deleted_at IS NULL").Where("a.appeal_id = ? AND a.deleted_at IS NULL", id).Take(&row).Error
	if err != nil {
		if err != gorm.ErrRecordNotFound {
			log.Printf("appeal effect lookup failed: %v", err)
		}
		return
	}
	if err := realtime.Default.Publish(row.AccountID, map[string]any{"type": "APPEAL_STATUS_CHANGED", "appealId": row.AppealID, "newStatus": row.ProcessStatus, "updatedAt": row.UpdatedAt}); err != nil {
		log.Printf("appeal effect failed: %v", err)
	}
}
