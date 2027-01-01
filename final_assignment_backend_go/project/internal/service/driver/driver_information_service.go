package driver

import (
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"

	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type DriverInformationService struct {
	repo *repo.DriverInformationRepo
}

func NewDriverInformationService(repo *repo.DriverInformationRepo) *DriverInformationService {
	return &DriverInformationService{repo: repo}
}

func (s *DriverInformationService) CreateDriver(driver *domain.DriverInformation) error {
	return s.CheckAndInsertIdempotency("", driver, "create")
}

func (s *DriverInformationService) DB() *gorm.DB { return s.repo.DB() }

func (s *DriverInformationService) CheckAndInsertIdempotency(key string, driver *domain.DriverInformation, operation string) error {
	return shared.WithIdempotency(s.DB(), key, "driver:"+operation, driver, func(tx *gorm.DB) error {
		if strings.EqualFold(operation, "create") {
			if driver.Status == "" {
				driver.Status = "Active"
			}
			if driver.CurrentPoints == 0 {
				driver.CurrentPoints = 12
			}
			insert := tx
			var omitted []string
			if driver.Gender == "" {
				omitted = append(omitted, "Gender")
			}
			if driver.IDCardNumber == "" {
				omitted = append(omitted, "IDCardNumber")
			}
			if driver.DriverLicenseNumber == "" {
				omitted = append(omitted, "DriverLicenseNumber")
			}
			if len(omitted) > 0 {
				insert = insert.Omit(omitted...)
			}
			return insert.Create(driver).Error
		}
		if !strings.EqualFold(operation, "update") {
			return fmt.Errorf("unsupported driver operation: %s", operation)
		}
		var stored domain.DriverInformation
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&stored, "driver_id = ?", driver.DriverID).Error; err != nil {
			return err
		}
		mergeDriver(&stored, driver)
		stored.UpdatedAt = shared.TimePtr(time.Now())
		if err := tx.Model(&stored).Omit("AuthUserID", "CurrentPoints", "TotalDeductedPoints", "CreatedAt", "CreatedBy", "DeletedAt").Updates(&stored).Error; err != nil {
			return err
		}
		if stored.AuthUserID != nil {
			var account domain.UserManagement
			if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&account, "user_id = ?", *stored.AuthUserID).Error; err != nil {
				return err
			}
			result := tx.Model(&domain.UserManagement{}).Where("user_id = ?", *stored.AuthUserID).Updates(map[string]any{
				"real_name": stored.Name, "contact_number": stored.ContactNumber, "email": stored.Email, "updated_at": stored.UpdatedAt,
			})
			if result.Error != nil {
				return result.Error
			}
		}
		*driver = stored
		return nil

	})
}

func (s *DriverInformationService) GetDriverById(id int) (*domain.DriverInformation, error) {
	var driver domain.DriverInformation
	err := s.DB().Where("driver_id = ?", id).First(&driver).Error
	return &driver, err
}

// Editable fields merge into the locked row; identity, points and creation
// metadata are maintained by their owning business commands.
func mergeDriver(stored, patch *domain.DriverInformation) {
	for _, pair := range []struct {
		target *string
		value  string
	}{
		{&stored.Name, patch.Name}, {&stored.IDCardNumber, patch.IDCardNumber}, {&stored.Gender, patch.Gender},
		{&stored.ContactNumber, patch.ContactNumber}, {&stored.Email, patch.Email}, {&stored.Address, patch.Address},
		{&stored.DriverLicenseNumber, patch.DriverLicenseNumber}, {&stored.LicenseType, shared.FirstNonEmpty(patch.LicenseType, patch.AllowedVehicleType)},
		{&stored.IssuingAuthority, patch.IssuingAuthority}, {&stored.Status, patch.Status}, {&stored.Remarks, patch.Remarks}, {&stored.UpdatedBy, patch.UpdatedBy},
	} {
		if pair.value != "" {
			*pair.target = pair.value
		}
	}
	for _, pair := range []struct {
		target **time.Time
		value  *time.Time
	}{
		{&stored.Birthdate, patch.Birthdate}, {&stored.FirstLicenseDate, patch.FirstLicenseDate}, {&stored.IssueDate, patch.IssueDate}, {&stored.ExpiryDate, patch.ExpiryDate},
	} {
		if pair.value != nil {
			*pair.target = pair.value
		}
	}
	stored.AllowedVehicleType = stored.LicenseType
}

func (s *DriverInformationService) GetAllDrivers() ([]domain.DriverInformation, error) {
	return s.repo.FindAll()
}

func (s *DriverInformationService) DeleteDriver(id int) error {
	return s.DB().Where("driver_id = ?", id).Delete(&domain.DriverInformation{}).Error
}

func (s *DriverInformationService) SearchByIdCardNumber(query string, page int, size int) ([]domain.DriverInformation, error) {
	return s.searchDrivers("id_card_number", query, page, size)
}

func (s *DriverInformationService) SearchByLicenseNumber(query string, page int, size int) ([]domain.DriverInformation, error) {
	return s.searchDrivers("driver_license_number", query, page, size)
}

func (s *DriverInformationService) SearchByName(query string, page int, size int) ([]domain.DriverInformation, error) {
	return s.searchDrivers("name", query, page, size)
}

func (s *DriverInformationService) searchDrivers(column string, query string, page int, size int) ([]domain.DriverInformation, error) {
	offset, limit := shared.PageBounds(page, size)
	var drivers []domain.DriverInformation
	err := s.DB().Where(column+" LIKE ?", shared.Like(query)).Offset(offset).Limit(limit).Find(&drivers).Error
	return drivers, err
}

func (s *DriverInformationService) ListForRequester(username string, elevated bool, accountIDs ...uint64) ([]domain.DriverInformation, error) {
	if elevated {
		return s.GetAllDrivers()
	}
	authID, ok := shared.RequesterAuthUserID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.DriverInformation{}, nil
	}
	var drivers []domain.DriverInformation
	err := s.DB().Where("auth_user_id = ?", authID).Find(&drivers).Error
	return drivers, err
}

func (s *DriverInformationService) FilterForRequester(username string, elevated bool, drivers []domain.DriverInformation, accountIDs ...uint64) []domain.DriverInformation {
	if elevated {
		return drivers
	}
	authID, ok := shared.RequesterAuthUserID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.DriverInformation{}
	}
	out := make([]domain.DriverInformation, 0, len(drivers))
	for _, driver := range drivers {
		if driver.AuthUserID != nil && *driver.AuthUserID == authID {
			out = append(out, driver)
		}
	}
	return out
}

func (s *DriverInformationService) CanAccess(username string, elevated bool, driver *domain.DriverInformation, accountIDs ...uint64) bool {
	if driver == nil {
		return false
	}
	if elevated {
		return true
	}
	authID, ok := shared.RequesterAuthUserID(s.DB(), username, accountIDs...)
	return ok && driver.AuthUserID != nil && *driver.AuthUserID == authID
}
