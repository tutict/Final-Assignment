package reliability

import (
	"encoding/json"
	"errors"
	"fmt"
	"reflect"
	"strings"
	"time"

	"github.com/google/uuid"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

var ErrClaimLost = fmt.Errorf("%w: idempotency claim ownership was lost", ErrInProgress)

type Claim struct {
	ID           int64
	Key          string
	Generation   int64
	Owner        string
	Fingerprint  string
	BusinessType string
	Method       string
	Path         string
}

func PayloadFingerprint(payload any) (string, error) {
	v := reflect.ValueOf(payload)
	if v.Kind() == reflect.Pointer {
		if v.IsNil() {
			return "", errors.New("payload is required")
		}
		v = v.Elem()
	}
	if v.Kind() == reflect.Struct {
		fields := make(map[string]any)
		for i := 0; i < v.NumField(); i++ {
			f := v.Type().Field(i)
			if !f.IsExported() {
				continue
			}
			switch f.Name {
			case "CreatedAt", "UpdatedAt", "CreatedTime", "ModifiedTime":
				continue
			}
			fields[f.Name] = v.Field(i).Interface()
		}
		payload = fields
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return "", err
	}
	return Fingerprint(string(raw)), nil
}

func Acquire(db *gorm.DB, key, businessType, method, path, fingerprint string, businessID *int64) (Claim, error) {
	db = Ledger(db)
	key = strings.TrimSpace(key)
	if key == "" {
		return Claim{}, ErrKeyRequired
	}
	var row RequestHistory
	err := db.Where("idempotency_key = ?", key).First(&row).Error
	if errors.Is(err, gorm.ErrRecordNotFound) {
		now := time.Now()
		row = RequestHistory{IdempotencyKey: key, RequestMethod: method, RequestURL: path, RequestParams: fingerprint, BusinessType: businessType, BusinessID: businessID, BusinessStatus: "PROCESSING", CreatedAt: now, UpdatedAt: now, Generation: 1, Owner: uuid.NewString()}
		result := db.Clauses(clause.OnConflict{DoNothing: true}).Create(&row)
		if result.Error != nil {
			return Claim{}, result.Error
		}
		// MySQL can report an existing row for ON DUPLICATE KEY even with an ID.
		var persisted RequestHistory
		if err := db.Where("idempotency_key = ?", key).First(&persisted).Error; err != nil {
			return Claim{}, err
		}
		if persisted.Owner == row.Owner {
			return claimFor(persisted), nil
		}
		row = persisted
	} else if err != nil {
		return Claim{}, err
	}
	if row.BusinessType != businessType || row.RequestMethod != method || row.RequestURL != path || !samePayload(row.RequestParams, fingerprint) {
		return Claim{}, ErrConflict
	}
	switch strings.ToUpper(row.BusinessStatus) {
	case "SUCCESS":
		return Claim{}, ErrReplay
	case "PROCESSING":
		if row.Generation == 0 || row.Owner == "" || time.Since(row.UpdatedAt) < ProcessingTTL {
			return Claim{}, ErrInProgress
		}
	case "FAILED":
		if row.Generation == 0 || !strings.HasPrefix(row.RequestParams, "sha256:") {
			return Claim{}, ErrConflict
		}
	default:
		return Claim{}, ErrConflict
	}
	next := claimFor(row)
	next.Generation++
	next.Owner = uuid.NewString()
	result := db.Model(&RequestHistory{}).Where("id = ? AND go_generation = ? AND go_owner = ? AND business_status = ? AND updated_at = ?", row.ID, row.Generation, row.Owner, row.BusinessStatus, row.UpdatedAt).
		Updates(map[string]any{"go_generation": next.Generation, "go_owner": next.Owner, "go_error": "", "business_status": "PROCESSING", "updated_at": time.Now()})
	if result.Error != nil {
		return Claim{}, result.Error
	}
	if result.RowsAffected != 1 {
		return Claim{}, ErrInProgress
	}
	return next, nil
}

func claimFor(row RequestHistory) Claim {
	return Claim{ID: row.ID, Key: row.IdempotencyKey, Generation: row.Generation, Owner: row.Owner, Fingerprint: row.RequestParams, BusinessType: row.BusinessType, Method: row.RequestMethod, Path: row.RequestURL}
}

func claimQuery(db *gorm.DB, c Claim) *gorm.DB {
	return Ledger(db).Model(&RequestHistory{}).Where("id = ? AND idempotency_key = ? AND go_generation = ? AND go_owner = ? AND business_status = ? AND request_params = ? AND business_type = ? AND request_method = ? AND request_url = ?", c.ID, c.Key, c.Generation, c.Owner, "PROCESSING", c.Fingerprint, c.BusinessType, c.Method, c.Path)
}

func Complete(db *gorm.DB, c Claim, businessID int64) error {
	updates := map[string]any{"business_status": "SUCCESS", "go_owner": "", "go_error": "", "updated_at": time.Now()}
	if businessID > 0 {
		updates["business_id"] = businessID
	}
	result := claimQuery(db, c).Updates(updates)
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected != 1 {
		return ErrClaimLost
	}
	return nil
}

func Fail(db *gorm.DB, c Claim, cause error) error {
	reason := cause.Error()
	if len(reason) > 500 {
		reason = reason[:500]
	}
	result := claimQuery(db, c).Updates(map[string]any{"business_status": "FAILED", "go_owner": "", "go_error": reason, "updated_at": time.Now()})
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected != 1 {
		return ErrClaimLost
	}
	return nil
}

func Run(db *gorm.DB, key, businessType, method, path, fingerprint string, write func(*gorm.DB) (int64, error)) error {
	c, err := Acquire(db, key, businessType, method, path, fingerprint, nil)
	if err != nil {
		return err
	}
	err = Ledger(db).Transaction(func(tx *gorm.DB) error {
		var row RequestHistory
		if err := claimQuery(tx, c).Clauses(clause.Locking{Strength: "UPDATE"}).First(&row).Error; err != nil {
			if errors.Is(err, gorm.ErrRecordNotFound) {
				return ErrClaimLost
			}
			return err
		}
		id, err := write(tx)
		if err != nil {
			return err
		}
		return Complete(tx, c, id)
	})
	if err != nil {
		failureErr := Fail(db, c, err)
		if failureErr != nil && !errors.Is(failureErr, ErrClaimLost) {
			return errors.Join(err, failureErr)
		}
	}
	return err
}
