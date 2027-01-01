package offense

import (
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/service/shared"
	"strconv"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"

	"gorm.io/gorm"
)

type DeductionInformationService struct {
	repo *repo.DeductionInformationRepo
}

func NewDeductionInformationService(repo *repo.DeductionInformationRepo) *DeductionInformationService {
	return &DeductionInformationService{repo: repo}
}

func (s *DeductionInformationService) CreateDeduction(deduction *domain.DeductionInformation) error {
	return s.repo.Create(deduction)
}

func (s *DeductionInformationService) DB() *gorm.DB { return s.repo.DB() }

func (s *DeductionInformationService) CheckAndInsertIdempotency(key string, deduction *domain.DeductionInformation, operation string) error {
	fingerprint, err := reliability.PayloadFingerprint(deduction)
	if err != nil {
		return err
	}
	method, url := "POST", "/api/deductions"
	if !strings.EqualFold(operation, "create") {
		method = "PUT"
		url = "/api/deductions/" + strconv.Itoa(deduction.DeductionID)
	}
	return reliability.Run(s.DB(), key, "DEDUCTION_"+strings.ToUpper(operation), method, url, fingerprint, func(tx *gorm.DB) (int64, error) {
		if strings.EqualFold(operation, "create") {
			if deduction.DeductionTime.IsZero() {
				deduction.DeductionTime = time.Now()
			}
			if strings.TrimSpace(deduction.ScoringCycle) == "" {
				deduction.ScoringCycle = defaultScoringCycle(deduction.DeductionTime)
			}
			if strings.TrimSpace(deduction.Status) == "" {
				deduction.Status = "Effective"
			}
			if strings.TrimSpace(deduction.Handler) == "" {
				deduction.Handler = "system"
			}
			db := tx
			err := db.Create(deduction).Error
			return int64(deduction.DeductionID), err
		}
		db := tx
		return int64(deduction.DeductionID), db.Save(deduction).Error

	})
}

func (s *DeductionInformationService) GetDeductionById(id string) (*domain.DeductionInformation, error) {
	parsed, err := shared.ParseID(id)
	if err != nil {
		return nil, err
	}
	var deduction domain.DeductionInformation
	err = s.DB().Where("deduction_id = ?", parsed).First(&deduction).Error
	return &deduction, err
}

func (s *DeductionInformationService) GetAllDeductions() ([]domain.DeductionInformation, error) {
	return s.repo.FindAll()
}

func (s *DeductionInformationService) DeleteDeduction(id string) error {
	parsed, err := shared.ParseID(id)
	if err != nil {
		return err
	}
	return s.DB().Where("deduction_id = ?", parsed).Delete(&domain.DeductionInformation{}).Error
}

func (s *DeductionInformationService) GetDeductionsByHandler(handler string) ([]domain.DeductionInformation, error) {
	var deductions []domain.DeductionInformation
	err := s.DB().Where("handler = ?", handler).Find(&deductions).Error
	return deductions, err
}

func (s *DeductionInformationService) GetDeductionsByTimeRange(start time.Time, end time.Time) ([]domain.DeductionInformation, error) {
	var deductions []domain.DeductionInformation
	err := s.DB().Where("deduction_time BETWEEN ? AND ?", domain.LocalDateTimeSQL(&start), domain.LocalDateTimeSQL(&end)).Find(&deductions).Error
	return deductions, err
}

func (s *DeductionInformationService) SearchByHandler(handler string, max int) ([]domain.DeductionInformation, error) {
	var deductions []domain.DeductionInformation
	err := s.DB().Where("handler LIKE ?", shared.Like(handler)).Limit(max).Find(&deductions).Error
	return deductions, err
}

func (s *DeductionInformationService) SearchByDeductionTimeRange(start time.Time, end time.Time, max int) ([]domain.DeductionInformation, error) {
	var deductions []domain.DeductionInformation
	err := s.DB().Where("deduction_time BETWEEN ? AND ?", domain.LocalDateTimeSQL(&start), domain.LocalDateTimeSQL(&end)).Limit(max).Find(&deductions).Error
	return deductions, err
}

func (s *DeductionInformationService) FilterForRequester(username string, elevated bool, deductions []domain.DeductionInformation, accountIDs ...uint64) []domain.DeductionInformation {
	if elevated {
		return deductions
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.DeductionInformation{}
	}
	out := make([]domain.DeductionInformation, 0, len(deductions))
	for _, item := range deductions {
		if item.DriverID == driverID {
			out = append(out, item)
		}
	}
	return out
}

func (s *DeductionInformationService) CanAccess(username string, elevated bool, deduction *domain.DeductionInformation, accountIDs ...uint64) bool {
	if deduction == nil {
		return false
	}
	if elevated {
		return true
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	return ok && deduction.DriverID == driverID
}

func (s *DeductionInformationService) ListForRequester(username string, elevated bool, accountIDs ...uint64) ([]domain.DeductionInformation, error) {
	if elevated {
		return s.GetAllDeductions()
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.DeductionInformation{}, nil
	}
	var deductions []domain.DeductionInformation
	err := s.DB().Where("driver_id = ?", driverID).Find(&deductions).Error
	return deductions, err
}

func defaultScoringCycle(when time.Time) string {
	year := when.Format("2006")
	nextYear, _ := strconv.Atoi(year)
	return year + "-" + strconv.Itoa(nextYear+1)
}
