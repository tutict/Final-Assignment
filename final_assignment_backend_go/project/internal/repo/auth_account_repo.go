package repo

import (
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
	"strings"
)

type AuthAccount struct {
	UserID        uint64 `gorm:"column:user_id"`
	Username      string `gorm:"column:username"`
	Password      string `gorm:"column:password"`
	Status        string `gorm:"column:status"`
	Email         string `gorm:"column:email"`
	ContactNumber string `gorm:"column:contact_number"`
}

type AuthAccountRepo struct{ db *gorm.DB }

func NewAuthAccountRepo(db *gorm.DB) *AuthAccountRepo { return &AuthAccountRepo{db: db} }
func (r *AuthAccountRepo) FindByUsername(name string) (*AuthAccount, error) {
	return r.find("username = ? AND deleted_at IS NULL", strings.TrimSpace(name))
}
func (r *AuthAccountRepo) FindByID(id uint64) (*AuthAccount, error) {
	return r.find("user_id = ? AND deleted_at IS NULL", id)
}
func (r *AuthAccountRepo) find(query string, arg any) (*AuthAccount, error) {
	var item AuthAccount
	err := r.db.Table("sys_user").Where(query, arg).Take(&item).Error
	return &item, err
}
func (r *AuthAccountRepo) Roles(id uint64) ([]string, error) {
	var roles []string
	err := r.db.Table("sys_role").Select("sys_role.role_code").Joins("JOIN sys_user_role ON sys_user_role.role_id = sys_role.role_id AND sys_user_role.deleted_at IS NULL").Where("sys_user_role.user_id = ? AND sys_role.deleted_at IS NULL", id).Pluck("sys_role.role_code", &roles).Error
	if err != nil {
		return nil, err
	}
	if len(roles) == 0 {
		return []string{"USER"}, nil
	}
	return roles, nil
}
func (r *AuthAccountRepo) DriverProfile(id uint64) (int64, string, error) {
	var item struct {
		DriverID int64
		Name     string
	}
	err := r.db.Table("driver_information").Where("auth_user_id = ? AND deleted_at IS NULL", id).Take(&item).Error
	return item.DriverID, item.Name, err
}
func (r *AuthAccountRepo) UsernameExists(name string) (bool, error) {
	var count int64
	err := r.db.Table("sys_user").Where("username = ? AND deleted_at IS NULL", name).Count(&count).Error
	return count > 0, err
}
func (r *AuthAccountRepo) List() ([]domain.UserManagement, error) {
	return NewUserManagementRepo(r.db).FindAll()
}
func (r *AuthAccountRepo) Register(user *domain.UserManagement) error {
	return r.db.Transaction(func(tx *gorm.DB) error {
		var role domain.RoleManagement
		if err := tx.Where("role_code = ?", "USER").First(&role).Error; err != nil {
			if !errors.Is(err, gorm.ErrRecordNotFound) {
				return err
			}
			role = domain.RoleManagement{RoleCode: "USER", RoleName: "普通用户", RoleType: "Business", DataScope: "Self", Status: "Active"}
			if err := tx.Clauses(clause.OnConflict{DoNothing: true}).Create(&role).Error; err != nil {
				return err
			}
			role = domain.RoleManagement{}
			if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("role_code = ?", "USER").First(&role).Error; err != nil {
				return err
			}
		}
		insert := tx
		if user.Gender == "" {
			insert = insert.Omit("Gender")
		}
		if err := insert.Create(user).Error; err != nil {
			return err
		}
		if err := tx.Create(&domain.SysUserRole{UserID: user.UserID, RoleID: role.RoleID}).Error; err != nil {
			return err
		}
		id := int64(user.UserID)
		name := user.RealName
		if name == "" {
			name = user.Username
		}
		driver := domain.DriverInformation{AuthUserID: &id, Name: name, Email: user.Email, ContactNumber: user.ContactNumber, CurrentPoints: 12, Status: "Active"}
		return tx.Omit("IDCardNumber", "DriverLicenseNumber", "Gender").Create(&driver).Error
	})
}
