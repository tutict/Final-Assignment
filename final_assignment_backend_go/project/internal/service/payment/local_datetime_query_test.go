package payment

import (
	"database/sql"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	driver "github.com/go-sql-driver/mysql"
	gormmysql "gorm.io/driver/mysql"
	"gorm.io/gorm"
	"testing"
	"time"
)

func TestLocalDateTimeQueriesIgnoreConnectionTimezone(t *testing.T) {
	for _, tc := range []struct {
		name       string
		loc        *time.Location
		start, end string
	}{
		{"UTC offset input", time.UTC, "2026-12-31T09:00:00+08:00", "2026-12-31T10:00:00+08:00"},
		{"nonUTC wall input", time.FixedZone("test", 8*3600), "2026-12-31T09:00:00", "2026-12-31T10:00:00"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			cfg, err := driver.ParseDSN(mysqltest.DSN(t))
			if err != nil {
				t.Fatal(err)
			}
			cfg.Loc = tc.loc
			connector, err := driver.NewConnector(cfg)
			if err != nil {
				t.Fatal(err)
			}
			pool := sql.OpenDB(connector)
			t.Cleanup(func() { pool.Close() })
			db, err := gorm.Open(gormmysql.New(gormmysql.Config{Conn: pool}), &gorm.Config{})
			if err != nil {
				t.Fatal(err)
			}
			if err := db.AutoMigrate(&domain.PaymentRecord{}); err != nil {
				t.Fatal(err)
			}
			wall := time.Date(2026, 12, 31, 9, 30, 0, 0, time.FixedZone("input", 8*3600))
			if err := db.Create(&domain.PaymentRecord{PaymentTime: &wall}).Error; err != nil {
				t.Fatal(err)
			}
			rows, err := NewPaymentRecordService(repo.NewPaymentRecordRepo(db)).SearchByPaymentTimeRange(tc.start, tc.end, 1, 10)
			if err != nil {
				t.Fatal(err)
			}
			if len(rows) != 1 {
				t.Fatalf("wall query returned %d rows", len(rows))
			}
		})
	}
}
