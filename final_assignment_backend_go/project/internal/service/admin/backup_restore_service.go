package admin

import (
	"final_assignment_backend_go/project/internal/service/shared"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"

	"gorm.io/gorm"
)

type BackupRestoreService struct {
	repo *repo.BackupRestoreRepo
}

func NewBackupRestoreService(repo *repo.BackupRestoreRepo) *BackupRestoreService {
	return &BackupRestoreService{repo: repo}
}

func (s *BackupRestoreService) CreateBackup(backup *domain.BackupRestore) error {
	return s.repo.Create(backup)
}

func (s *BackupRestoreService) DB() *gorm.DB { return s.repo.DB() }

func (s *BackupRestoreService) CheckAndInsertIdempotency(key string, backup *domain.BackupRestore, operation string) error {
	return shared.WithIdempotency(s.DB(), key, "backup:"+operation, backup, func(tx *gorm.DB) error {
		if strings.EqualFold(operation, "create") {
			if backup.BackupTime.IsZero() {
				backup.BackupTime = time.Now()
			}
			if strings.TrimSpace(backup.BackupFilePath) == "" {
				backup.BackupFilePath = backup.BackupFileName
			}
			if strings.TrimSpace(backup.BackupType) == "" {
				backup.BackupType = "Full"
			}
			if strings.TrimSpace(backup.Status) == "" {
				backup.Status = "Success"
			}
			return tx.Create(backup).Error
		}
		return tx.Save(backup).Error

	})
}

func (s *BackupRestoreService) GetAllBackups() ([]domain.BackupRestore, error) {
	return s.repo.FindAll()
}

func (s *BackupRestoreService) GetBackupById(id string) (*domain.BackupRestore, error) {
	parsed, err := shared.ParseID(id)
	if err != nil {
		return nil, err
	}
	var backup domain.BackupRestore
	err = s.DB().Where("backup_id = ?", parsed).First(&backup).Error
	return &backup, err
}

func (s *BackupRestoreService) DeleteBackup(id string) error {
	parsed, err := shared.ParseID(id)
	if err != nil {
		return err
	}
	return s.DB().Where("backup_id = ?", parsed).Delete(&domain.BackupRestore{}).Error
}

func (s *BackupRestoreService) GetBackupByFileName(name string) (*domain.BackupRestore, error) {
	var backup domain.BackupRestore
	err := s.DB().Where("backup_file_name = ?", name).First(&backup).Error
	return &backup, err
}

func (s *BackupRestoreService) GetBackupsByTime(t time.Time) ([]domain.BackupRestore, error) {
	var backups []domain.BackupRestore
	err := s.DB().Where("DATE(backup_time) = DATE(?)", t.Format("2006-01-02")).Find(&backups).Error
	return backups, err
}
