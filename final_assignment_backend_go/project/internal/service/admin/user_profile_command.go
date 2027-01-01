package admin

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/service/shared"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
	"strings"
	"time"
)

func (s *UserManagementService) ApplyPatch(key string, id int, patch domain.UserProfilePatch, scope string) (*domain.UserManagement, error) {
	if id <= 0 {
		return nil, errors.New("user id is required")
	}
	if scope != "admin" && scope != "profile" && scope != "password" {
		return nil, errors.New("invalid user mutation scope")
	}
	if scope == "profile" {
		patch = domain.UserProfilePatch{RealName: patch.RealName, Email: patch.Email, ContactNumber: patch.ContactNumber, PhoneNumber: patch.PhoneNumber, Remarks: patch.Remarks, Gender: patch.Gender}
	}
	if scope == "password" {
		patch = domain.UserProfilePatch{Password: patch.Password}
	}
	if patch.Password != nil && *patch.Password != "" {
		if err := shared.ValidateNewPassword(*patch.Password); err != nil {
			return nil, err
		}
	}
	if patch.ContactNumber == nil || strings.TrimSpace(*patch.ContactNumber) == "" {
		patch.ContactNumber = patch.PhoneNumber
	}
	patch.PhoneNumber = nil
	var user domain.UserManagement
	payload := struct {
		UserID int
		Scope  string
		Patch  domain.UserProfilePatch
	}{id, scope, patch}
	write := func(tx *gorm.DB) error {
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&user, "user_id = ?", id).Error; err != nil {
			return err
		}
		updates := map[string]any{"updated_at": time.Now()}
		text := func(column string, value *string) {
			if value != nil && strings.TrimSpace(*value) != "" {
				updates[column] = strings.TrimSpace(*value)
			}
		}
		if scope != "password" {
			text("real_name", patch.RealName)
			text("gender", patch.Gender)
			text("email", patch.Email)
			text("remarks", patch.Remarks)
			if patch.ContactNumber != nil && !strings.Contains(*patch.ContactNumber, "*") {
				text("contact_number", patch.ContactNumber)
			}
		}
		if scope == "admin" {
			text("username", patch.Username)
			text("department", patch.Department)
			text("position", patch.Position)
			text("status", patch.Status)
			text("gender", patch.Gender)
			text("employee_number", patch.EmployeeNumber)
			if patch.AccountExpiryDate != nil {
				updates["account_expiry_date"] = patch.AccountExpiryDate.Format("2006-01-02")
			}
		}
		if patch.Password != nil && *patch.Password != "" {
			hash, err := shared.HashPassword(*patch.Password)
			if err != nil {
				return err
			}
			updates["password"] = hash
		}
		if err := tx.Model(&user).Updates(updates).Error; err != nil {
			return err
		}
		return tx.First(&user, "user_id = ?", id).Error
	}
	err := shared.WithIdempotency(s.DB(), key, "user:"+scope, payload, write)
	if err != nil {
		return nil, err
	}
	return &user, nil
}

func (s *UserManagementService) SearchUsers(field, value, match string, page, size int) ([]domain.UserManagement, error) {
	columns := map[string]string{"username": "username", "real-name": "real_name", "contact": "contact_number", "status": "status", "department": "department", "id-card": "id_card_number"}
	column, ok := columns[field]
	if !ok {
		return nil, errors.New("invalid user search field")
	}
	offset, limit := shared.PageBounds(page, size)
	query := s.DB()
	if match == "prefix" {
		query = query.Where(column+" LIKE ?", shared.PrefixLike(value))
	} else if match == "fuzzy" {
		query = query.Where(column+" LIKE ?", shared.Like(value))
	} else if match == "exact" {
		query = query.Where(column+" = ?", value)
	} else {
		return nil, errors.New("invalid user search match")
	}
	rows := []domain.UserManagement{}
	err := query.Order("user_id").Offset(offset).Limit(limit).Find(&rows).Error
	return rows, err
}
