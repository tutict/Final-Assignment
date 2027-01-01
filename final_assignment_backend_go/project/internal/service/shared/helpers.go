package shared

import (
	"fmt"
	"strconv"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/reliability"
	"golang.org/x/crypto/bcrypt"
	"gorm.io/gorm"
)

var ErrNotFound = gorm.ErrRecordNotFound

func WithIdempotency(db *gorm.DB, key, operation string, payload any, write func(*gorm.DB) error) error {
	if strings.TrimSpace(key) == "" {
		return db.Transaction(write)
	}
	fingerprint, err := reliability.PayloadFingerprint(payload)
	if err != nil {
		return err
	}
	return reliability.Run(db, key, strings.ToUpper(strings.ReplaceAll(operation, ":", "_")), "INTERNAL", operation, fingerprint, func(tx *gorm.DB) (int64, error) { return 0, write(tx) })
}

func ParseID(value string) (int, error) {
	id, err := strconv.Atoi(strings.TrimSpace(value))
	if err != nil || id <= 0 {
		return 0, fmt.Errorf("invalid id: %s", value)
	}
	return id, nil
}

func PageBounds(page int, size int) (int, int) {
	if page < 1 {
		page = 1
	}
	if size < 1 {
		size = 10
	}
	if size > 100 {
		size = 100
	}
	return (page - 1) * size, size
}

func Like(value string) string {
	return "%" + strings.TrimSpace(value) + "%"
}

func PrefixLike(value string) string {
	return strings.TrimSpace(value) + "%"
}

func TimePtr(t time.Time) *time.Time {
	return &t
}

func IsMissingTable(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	return strings.Contains(msg, "1146") || strings.Contains(msg, "doesn't exist") || strings.Contains(msg, "does not exist")
}

func RequesterDriverID(db *gorm.DB, username string, accountIDs ...uint64) (int, bool) {
	username = strings.TrimSpace(username)
	if len(accountIDs) > 0 && accountIDs[0] == 0 || len(accountIDs) == 0 && username == "" {
		return 0, false
	}
	var id int
	query := db.Table("driver_information").
		Select("driver_information.driver_id").
		Joins("JOIN sys_user ON sys_user.user_id = driver_information.auth_user_id AND sys_user.deleted_at IS NULL").
		Where("driver_information.deleted_at IS NULL")
	if len(accountIDs) > 0 {
		query = query.Where("sys_user.user_id = ?", accountIDs[0])
	} else {
		query = query.Where("sys_user.username = ?", username)
	}
	err := query.
		Limit(1).
		Scan(&id).Error
	return id, err == nil && id > 0
}

func DistinctStrings(db *gorm.DB, table string, column string, prefix string, limit int) []string {
	if limit <= 0 {
		limit = 10
	}
	if limit > 50 {
		limit = 50
	}
	var values []string
	query := db.Table(table).Select("DISTINCT " + column).Where(column + " IS NOT NULL AND " + column + " <> ''")
	if strings.TrimSpace(prefix) != "" {
		query = query.Where(column+" LIKE ?", PrefixLike(prefix))
	}
	_ = query.Order(column).Limit(limit).Pluck(column, &values).Error
	return values
}

func FirstNonEmpty(values ...string) string {
	for _, value := range values {
		if strings.TrimSpace(value) != "" {
			return value
		}
	}
	return ""
}

func AtoiDefault(value string, fallback int) int {
	if parsed, err := strconv.Atoi(strings.TrimSpace(value)); err == nil {
		return parsed
	}
	return fallback
}

func RequesterAuthUserID(db *gorm.DB, username string, accountIDs ...uint64) (int64, bool) {
	username = strings.TrimSpace(username)
	if len(accountIDs) > 0 && accountIDs[0] == 0 || len(accountIDs) == 0 && username == "" {
		return 0, false
	}
	var id int64
	query := db.Table("sys_user").
		Select("user_id").
		Where("deleted_at IS NULL")
	if len(accountIDs) > 0 {
		query = query.Where("user_id = ?", accountIDs[0])
	} else {
		query = query.Where("username = ?", username)
	}
	err := query.
		Limit(1).
		Scan(&id).Error
	return id, err == nil && id > 0
}

func HashPassword(password string) (string, error) {
	bytes, err := bcrypt.GenerateFromPassword([]byte(password), bcrypt.DefaultCost)
	return string(bytes), err
}
