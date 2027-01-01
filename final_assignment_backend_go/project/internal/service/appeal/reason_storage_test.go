package appeal

import (
	"context"
	"errors"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/go-sql-driver/mysql"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"
)

func TestPublished500CharacterReasonFitsDatabase(t *testing.T) {
	db := mysqltest.Open(t, &domain.AppealManagement{}, &reliability.RequestHistory{})
	if err := db.Exec("ALTER TABLE appeal_record MODIFY rejection_reason VARCHAR(255) NULL").Error; err != nil {
		t.Fatal(err)
	}
	_, file, _, _ := runtime.Caller(0)
	migration, err := os.ReadFile(filepath.Join(filepath.Dir(file), "../../../../database/migrations/000006_appeal_reason_capacity.up.sql"))
	if err != nil {
		t.Fatal(err)
	}
	if err := db.Exec(string(migration)).Error; err != nil {
		t.Fatal(err)
	}
	row := domain.AppealManagement{AppealTime: time.Now(), ProcessStatus: "Under_Review"}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	reason := strings.Repeat("证", 500)
	svc := NewAppealManagementService(repo.NewAppealManagementRepo(db))
	saved, err := svc.TriggerEvent(int64(row.AppealID), "REJECT", "reason-storage", reason)
	if err != nil {
		t.Fatal(err)
	}
	if saved.RejectionReason != reason {
		t.Fatal("reason changed")
	}
	var reloaded domain.AppealManagement
	if err := db.First(&reloaded, row.AppealID).Error; err != nil {
		t.Fatal(err)
	}
	if reloaded.RejectionReason != reason {
		t.Fatal("stored reason changed")
	}
	down, err := os.ReadFile(filepath.Join(filepath.Dir(file), "../../../../database/migrations/000006_appeal_reason_capacity.down.sql"))
	if err != nil {
		t.Fatal(err)
	}
	pool, err := db.DB()
	if err != nil {
		t.Fatal(err)
	}
	conn, err := pool.Conn(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	var rollbackErr error
	var failedStatement string
	for _, statement := range strings.Split(string(down), ";") {
		if strings.TrimSpace(statement) == "" {
			continue
		}
		if _, err := conn.ExecContext(context.Background(), statement); err != nil {
			rollbackErr = err
			failedStatement = strings.TrimSpace(statement)
			break
		}
	}
	if rollbackErr == nil {
		t.Fatal("rollback truncated a 500-character reason")
	}
	var mysqlError *mysql.MySQLError
	if !strings.HasPrefix(strings.ToUpper(failedStatement), "ALTER TABLE") || !errors.As(rollbackErr, &mysqlError) || (mysqlError.Number != 1406 && mysqlError.Number != 1265) {
		t.Fatalf("rollback failed before truncation guard: %s: %v", failedStatement, rollbackErr)
	}
	var capacity int
	if err := conn.QueryRowContext(context.Background(), "SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='appeal_record' AND column_name='rejection_reason'").Scan(&capacity); err != nil {
		t.Fatal(err)
	}
	if capacity != 500 {
		t.Fatalf("failed rollback changed capacity to %d", capacity)
	}
	var retained string
	if err := conn.QueryRowContext(context.Background(), "SELECT rejection_reason FROM appeal_record WHERE appeal_id = ?", row.AppealID).Scan(&retained); err != nil {
		t.Fatal(err)
	}
	if retained != reason {
		t.Fatal("rollback altered the stored reason")
	}
}
