package reliability

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"time"

	"gorm.io/gorm"
)

var (
	ErrKeyRequired      = errors.New("Idempotency-Key must not be blank")
	ErrReplay           = errors.New("duplicate ledger request")
	ErrConflict         = errors.New("Idempotency-Key was reused with a different payload")
	ErrInProgress       = errors.New("Idempotency-Key is already in progress")
	ErrMutationConflict = errors.New("record was updated concurrently")
)

type RequestHistory struct {
	ID             int64     `gorm:"column:id;primaryKey"`
	IdempotencyKey string    `gorm:"column:idempotency_key;size:255;uniqueIndex"`
	RequestMethod  string    `gorm:"column:request_method"`
	RequestURL     string    `gorm:"column:request_url"`
	RequestParams  string    `gorm:"column:request_params"`
	BusinessType   string    `gorm:"column:business_type"`
	BusinessID     *int64    `gorm:"column:business_id"`
	UserID         *uint64   `gorm:"column:user_id"`
	BusinessStatus string    `gorm:"column:business_status"`
	CreatedAt      time.Time `gorm:"column:created_at"`
	UpdatedAt      time.Time `gorm:"column:updated_at"`
	Generation     int64     `gorm:"column:go_generation;not null;default:0"`
	Owner          string    `gorm:"column:go_owner;size:64;not null;default:''"`
	LastError      string    `gorm:"column:go_error;size:500;not null;default:''"`
}

func (RequestHistory) TableName() string { return "sys_request_history" }

func Fingerprint(canonical string) string {
	sum := sha256.Sum256([]byte(canonical))
	return "sha256:" + hex.EncodeToString(sum[:])
}

func ReconcileStale(db *gorm.DB, now time.Time) (int, error) {
	cutoff := now.Add(-ProcessingTTL)
	var rows []RequestHistory
	if err := db.Where("business_status = ? AND updated_at < ? AND go_generation > 0 AND go_owner <> ''", "PROCESSING", cutoff).Find(&rows).Error; err != nil {
		return 0, err
	}
	changed := 0
	for _, row := range rows {
		result := claimQuery(db, claimFor(row)).Where("updated_at = ? AND updated_at < ?", row.UpdatedAt, cutoff).
			Updates(map[string]any{"business_status": "FAILED", "go_owner": "", "go_error": "expired managed claim; transaction did not complete", "updated_at": now})
		if result.Error != nil {
			return changed, result.Error
		}
		changed += int(result.RowsAffected)
	}
	return changed, nil
}
