package appeal

import (
	"errors"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/service/shared"
	"strconv"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"

	"github.com/google/uuid"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

type AppealManagementService struct {
	repo *repo.AppealManagementRepo
}

var ErrOwnership = errors.New("appeal offense is outside the current user's scope")

func NewAppealManagementService(repo *repo.AppealManagementRepo) *AppealManagementService {
	return &AppealManagementService{repo: repo}
}

func (s *AppealManagementService) CreateAppeal(appeal *domain.AppealManagement) error {
	err := s.DB().Transaction(func(tx *gorm.DB) error { return createAppeal(tx, appeal) })
	if err == nil {
		shared.EmitAppeal(s.DB(), appeal.AppealID)
	}
	return err
}

func (s *AppealManagementService) DB() *gorm.DB {
	return s.repo.DB()
}

func (s *AppealManagementService) CreateForRequester(key string, item *domain.AppealManagement, username string, elevated bool, accountIDs ...uint64) (*domain.AppealManagement, error) {
	if item == nil {
		return nil, errors.New("appeal is required")
	}
	if !elevated {
		driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
		if !ok {
			return nil, ErrOwnership
		}
		item.DriverID = &driverID
	}
	item.CreatedBy = username
	item.UpdatedBy = username
	item.CreatedAt = nil
	item.UpdatedAt = nil
	item.DeletedAt = gorm.DeletedAt{}
	item.AppealID = 0
	item.ProcessStatus = "Unprocessed"
	item.AcceptanceStatus = "Pending"
	item.RejectionReason = ""
	item.ProcessResult = ""
	item.ProcessHandler = ""
	item.ProcessTime = nil
	item.AcceptanceHandler = ""
	item.AcceptanceTime = nil
	return s.CheckAndInsertIdempotency(key, item, "create")
}

func (s *AppealManagementService) CheckAndInsertIdempotency(key string, appeal *domain.AppealManagement, operation string) (*domain.AppealManagement, error) {
	if appeal == nil {
		return nil, errors.New("appeal is required")
	}
	appeal.AppealTime = domain.AsLocalDateTime(appeal.AppealTime)
	if strings.EqualFold(operation, "create") || appeal.AppealType != "" {
		appeal.AppealType = normalizeAppealType(appeal.AppealType)
	}
	fingerprint, err := reliability.PayloadFingerprint(appeal)
	if err != nil {
		return nil, err
	}
	method, url := "POST", "/api/appeals"
	if !strings.EqualFold(operation, "create") {
		method = "PUT"
		url = "/api/appeals/" + strconv.Itoa(appeal.AppealID)
	}
	err = reliability.Run(s.DB(), key, "APPEAL_"+strings.ToUpper(operation), method, url, fingerprint, func(tx *gorm.DB) (int64, error) {
		switch strings.ToLower(operation) {
		case "create":
			err := createAppeal(tx, appeal)
			return int64(appeal.AppealID), err
		case "update":
			var existing domain.AppealManagement
			db := tx
			if err := db.Where("appeal_id = ?", appeal.AppealID).First(&existing).Error; err != nil {
				return 0, err
			}
			if appeal.UpdatedAt != nil && existing.UpdatedAt != nil && appeal.UpdatedAt.Before(*existing.UpdatedAt) {
				return 0, reliability.ErrMutationConflict
			}
			merged := existing
			mergeAppeal(&merged, appeal)
			merged.UpdatedAt = shared.TimePtr(time.Now())
			query := db.Model(&domain.AppealManagement{}).Where("appeal_id = ? AND process_status = ?", appeal.AppealID, existing.ProcessStatus)
			if existing.UpdatedAt != nil {
				query = query.Where("updated_at = ?", *existing.UpdatedAt)
			}
			result := query.Select("*").Updates(&merged)
			if result.Error != nil {
				return 0, result.Error
			}
			if result.RowsAffected != 1 {
				return 0, reliability.ErrMutationConflict
			}
			*appeal = merged
			return int64(appeal.AppealID), nil
		default:
			return 0, errors.New("unsupported appeal operation")
		}

	})
	if err != nil {
		return nil, err
	}
	shared.EmitAppeal(s.DB(), appeal.AppealID)
	return appeal, nil
}

func createAppeal(tx *gorm.DB, item *domain.AppealManagement) error {
	if item == nil {
		return errors.New("appeal must not be null")
	}
	if item.OffenseID <= 0 {
		return errors.New("offenseId is required")
	}
	var offense domain.OffenseInformation
	if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&offense, "offense_id = ?", item.OffenseID).Error; err != nil {
		return err
	}
	if item.DriverID != nil && (offense.DriverID == nil || *item.DriverID != *offense.DriverID) {
		return ErrOwnership
	}
	item.DriverID = offense.DriverID
	if item.AppealTime.IsZero() {
		item.AppealTime = time.Now()
	}
	if item.AppealNumber == "" {
		item.AppealNumber = "AP" + strings.ReplaceAll(uuid.NewString(), "-", "")
	}
	if item.AppealType == "" {
		item.AppealType = "Other"
	}
	if item.AcceptanceStatus == "" {
		item.AcceptanceStatus = "Pending"
	}
	if item.ProcessStatus == "" {
		item.ProcessStatus = "Unprocessed"
	}
	if err := validateAppealStatus("", item.ProcessStatus); err != nil {
		return err
	}
	insert := tx
	if item.EvidenceURLs == "" {
		insert = insert.Omit("EvidenceURLs")
	}
	if err := insert.Create(item).Error; err != nil {
		return err
	}
	return syncOffense(tx, item)
}

func mergeAppeal(stored, patch *domain.AppealManagement) {
	for _, pair := range []struct {
		target *string
		value  string
	}{
		{&stored.AppellantName, patch.AppellantName}, {&stored.AppellantIDCard, patch.AppellantIDCard}, {&stored.AppellantContact, patch.AppellantContact},
		{&stored.AppellantEmail, patch.AppellantEmail}, {&stored.AppellantAddress, patch.AppellantAddress}, {&stored.AppealType, patch.AppealType},
		{&stored.AppealReason, patch.AppealReason}, {&stored.EvidenceDescription, patch.EvidenceDescription}, {&stored.EvidenceURLs, patch.EvidenceURLs},
		{&stored.Remarks, patch.Remarks}, {&stored.UpdatedBy, patch.UpdatedBy},
	} {
		if pair.value != "" {
			*pair.target = pair.value
		}
	}
}

func syncOffense(tx *gorm.DB, item *domain.AppealManagement) error {
	if item.OffenseID <= 0 {
		return nil
	}
	var offense domain.OffenseInformation
	if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).First(&offense, "offense_id = ?", item.OffenseID).Error; err != nil {
		return err
	}
	next := ""
	switch item.ProcessStatus {
	case "Unprocessed", "Under_Review":
		next = "Appealing"
	case "Approved":
		next = "Appeal_Approved"
	case "Rejected":
		next = "Appeal_Rejected"
	case "Withdrawn":
		if offense.ProcessStatus == "Appealing" {
			next = "Unprocessed"
		}
	}
	if next == "" || offense.ProcessStatus == next {
		return nil
	}
	return tx.Model(&offense).Updates(map[string]any{"process_status": next, "updated_at": time.Now()}).Error
}

func (s *AppealManagementService) PageForRequester(username string, elevated bool, search string, page, size int, accountIDs ...uint64) (domain.Page[domain.AppealManagement], error) {
	offset, limit := shared.PageBounds(page, size)
	result := domain.Page[domain.AppealManagement]{Content: []domain.AppealManagement{}, Page: page, Size: limit}
	query := s.DB().Model(&domain.AppealManagement{})
	if !elevated {
		driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
		if !ok {
			return result, nil
		}
		query = query.Where("driver_id = ?", driverID)
	}
	if strings.TrimSpace(search) != "" {
		pattern := shared.Like(search)
		query = query.Where("appeal_number LIKE ? OR appellant_name LIKE ? OR appeal_reason LIKE ? OR process_status LIKE ?", pattern, pattern, pattern, pattern)
	}
	if err := query.Count(&result.Total).Error; err != nil {
		return result, err
	}
	err := query.Order("appeal_id DESC").Offset(offset).Limit(limit).Find(&result.Content).Error
	return result, err
}

func (s *AppealManagementService) GetAppealByID(id uint) (*domain.AppealManagement, error) {
	var appeal domain.AppealManagement
	err := s.DB().Where("appeal_id = ?", id).First(&appeal).Error
	return &appeal, err
}

func (s *AppealManagementService) GetAllAppeals() ([]domain.AppealManagement, error) {
	return s.repo.FindAll()
}

func (s *AppealManagementService) DeleteAppeal(id uint) error {
	return s.DB().Where("appeal_id = ?", id).Delete(&domain.AppealManagement{}).Error
}

func (s *AppealManagementService) GetAppealsByProcessStatus(status string) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("process_status = ?", status).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) GetAppealsByAppellantName(name string) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("appellant_name LIKE ?", shared.Like(name)).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) GetOffenseByAppealID(id uint) (*domain.OffenseInformation, error) {
	appeal, err := s.GetAppealByID(id)
	if err != nil {
		return nil, err
	}
	var offense domain.OffenseInformation
	err = s.DB().Where("offense_id = ?", appeal.OffenseID).First(&offense).Error
	return &offense, err
}

func (s *AppealManagementService) GetAppealsByIdCardNumber(idCard string) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("appellant_id_card = ?", idCard).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) GetAppealsByContactNumber(contact string) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("appellant_contact = ?", contact).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) GetAppealsByOffenseID(offenseID uint) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("offense_id = ?", offenseID).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) GetAppealsByTimeRange(start time.Time, end time.Time) ([]domain.AppealManagement, error) {
	var appeals []domain.AppealManagement
	err := s.DB().Where("appeal_time BETWEEN ? AND ?", domain.LocalDateTimeSQL(&start), domain.LocalDateTimeSQL(&end)).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) FilterForRequester(username string, elevated bool, appeals []domain.AppealManagement, accountIDs ...uint64) []domain.AppealManagement {
	if elevated {
		return appeals
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.AppealManagement{}
	}
	out := make([]domain.AppealManagement, 0, len(appeals))
	for _, appeal := range appeals {
		if appeal.DriverID != nil && *appeal.DriverID == driverID {
			out = append(out, appeal)
		}
	}
	return out
}

func (s *AppealManagementService) CanAccess(username string, elevated bool, appeal *domain.AppealManagement, accountIDs ...uint64) bool {
	if appeal == nil {
		return false
	}
	if elevated {
		return true
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	return ok && appeal.DriverID != nil && *appeal.DriverID == driverID
}

func (s *AppealManagementService) ListForRequester(username string, elevated bool, accountIDs ...uint64) ([]domain.AppealManagement, error) {
	if elevated {
		return s.GetAllAppeals()
	}
	driverID, ok := shared.RequesterDriverID(s.DB(), username, accountIDs...)
	if !ok {
		return []domain.AppealManagement{}, nil
	}
	var appeals []domain.AppealManagement
	err := s.DB().Where("driver_id = ?", driverID).Find(&appeals).Error
	return appeals, err
}

func (s *AppealManagementService) CountAppealsByStatus(status string) (int64, error) {
	var count int64
	err := s.DB().Model(&domain.AppealManagement{}).Where("process_status = ?", status).Count(&count).Error
	return count, err
}

func validateAppealStatus(from string, to string) error {
	next := strings.ToUpper(strings.TrimSpace(to))
	if next == "" {
		return errors.New("appeal status is required")
	}
	valid := map[string]bool{
		"PENDING":      true,
		"PROCESSING":   true,
		"APPROVED":     true,
		"REJECTED":     true,
		"COMPLETED":    true,
		"UNPROCESSED":  true,
		"UNDER_REVIEW": true,
		"UNDER-REVIEW": true,
		"WITHDRAWN":    true,
		"ACCEPTED":     true,
	}
	if !valid[next] {
		return errors.New("invalid appeal status")
	}
	current := strings.ToUpper(strings.TrimSpace(from))
	if current == "" || current == next {
		return nil
	}
	if current == "APPROVED" || current == "REJECTED" || current == "COMPLETED" {
		return errors.New("terminal appeal status cannot be changed")
	}
	return nil
}

type AppealService = AppealManagementService

func (s *AppealManagementService) CreateAppealReview(appealID int, key string, review *domain.AppealReview) (*domain.AppealReview, error) {
	if review == nil {
		return nil, errors.New("appeal review must not be null")
	}
	if appealID <= 0 {
		return nil, errors.New("appealId must be greater than zero")
	}
	if strings.TrimSpace(review.ReviewLevel) == "" || strings.TrimSpace(review.Reviewer) == "" || strings.TrimSpace(review.ReviewResult) == "" {
		return nil, errors.New("reviewLevel, reviewer, and reviewResult are required")
	}
	review.AppealID = appealID
	fingerprint, err := reliability.PayloadFingerprint(review)
	if err != nil {
		return nil, err
	}
	err = reliability.Run(s.DB(), key, "APPEAL_REVIEW_CREATE", "POST", "/api/appeals/"+strconv.Itoa(appealID)+"/reviews", fingerprint, func(tx *gorm.DB) (int64, error) {
		if review.ReviewTime.IsZero() {
			review.ReviewTime = time.Now()
		}
		db := tx
		insert := db
		if strings.TrimSpace(review.SuggestedAction) == "" {
			insert = insert.Omit("SuggestedAction")
		}
		writeErr := insert.Create(review).Error
		return int64(review.ReviewID), writeErr

	})
	if err != nil {
		return nil, err
	}
	return review, nil
}

func (s *AppealManagementService) ListAppealReviews() ([]domain.AppealReview, error) {
	var rows []domain.AppealReview
	err := s.DB().Order("review_id desc").Find(&rows).Error
	if shared.IsMissingTable(err) {
		return []domain.AppealReview{}, nil
	}
	return rows, err
}

func (s *AppealManagementService) UpdateAppealReview(review *domain.AppealReview) (*domain.AppealReview, error) {
	if review == nil || review.ReviewID <= 0 {
		return nil, errors.New("review id is required")
	}
	var existing domain.AppealReview
	if err := s.DB().First(&existing, review.ReviewID).Error; err != nil {
		return nil, err
	}
	if strings.TrimSpace(review.ReviewLevel) != "" {
		existing.ReviewLevel = review.ReviewLevel
	}
	if strings.TrimSpace(review.Reviewer) != "" {
		existing.Reviewer = review.Reviewer
	}
	if strings.TrimSpace(review.ReviewerDept) != "" {
		existing.ReviewerDept = review.ReviewerDept
	}
	if strings.TrimSpace(review.ReviewResult) != "" {
		existing.ReviewResult = review.ReviewResult
	}
	if review.ReviewOpinion != "" {
		existing.ReviewOpinion = review.ReviewOpinion
	}
	if strings.TrimSpace(review.SuggestedAction) != "" {
		existing.SuggestedAction = review.SuggestedAction
	}
	if !review.ReviewTime.IsZero() {
		existing.ReviewTime = review.ReviewTime
	}
	existing.SuggestedFineAmount = review.SuggestedFineAmount
	existing.SuggestedPoints = review.SuggestedPoints
	if review.Remarks != "" {
		existing.Remarks = review.Remarks
	}
	return &existing, s.DB().Save(&existing).Error
}

func (s *AppealManagementService) DeleteAppealReview(id int) error {
	if id <= 0 {
		return errors.New("invalid review id")
	}
	result := s.DB().Delete(&domain.AppealReview{}, id)
	if result.Error != nil {
		return result.Error
	}
	if result.RowsAffected == 0 {
		return gorm.ErrRecordNotFound
	}
	return nil
}
