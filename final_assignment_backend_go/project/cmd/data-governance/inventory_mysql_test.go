package main

import (
	"context"
	"database/sql"
	"net"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	mysql "github.com/go-sql-driver/mysql"
)

func TestInventoryUsesReadOnlyAccountAndKeepsMySQLOriginals(t *testing.T) {
	dsn := mysqltest.DSN(t) // Only an explicitly supplied disposable test server.
	cfg, err := mysql.ParseDSN(dsn)
	if err != nil {
		t.Fatal(err)
	}
	db, err := sql.Open("mysql", dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	statements := []string{
		"CREATE TABLE sys_user(user_id BIGINT UNSIGNED PRIMARY KEY,username VARCHAR(128),status VARCHAR(32)) ENGINE=InnoDB",
		"INSERT INTO sys_user VALUES(1,'account:1','Active'),(2,'alice','Active')",
		"CREATE TABLE offense_record(offense_id BIGINT UNSIGNED PRIMARY KEY,offense_time DATETIME(6),created_at TIMESTAMP(6)) ENGINE=InnoDB",
		"INSERT INTO offense_record VALUES(9007199254740993,'2026-12-31 01:30:00.123456','2026-12-31 01:30:00.123456')",
		"CREATE TABLE consultation_feedback(feedback_id BIGINT PRIMARY KEY,username VARCHAR(128),content TEXT,contact VARCHAR(128),idempotency_key VARCHAR(128),created_at DATETIME(6)) ENGINE=InnoDB",
		"INSERT INTO consultation_feedback VALUES(7,'alice',CONVERT(0xE8AF813F USING utf8mb4),'',NULL,'2026-12-31 01:30:00.123456')",
		"CREATE TABLE sys_request_history(id BIGINT PRIMARY KEY,business_type VARCHAR(64),business_status VARCHAR(32),business_id BIGINT,user_id BIGINT,request_method VARCHAR(16),request_url VARCHAR(256),go_generation BIGINT) ENGINE=InnoDB",
		"INSERT INTO sys_request_history VALUES(1,'FEEDBACK_CREATE','SUCCESS',7,1,'POST','/api/progress',0)",
		"CREATE TABLE rag_document(id VARCHAR(64) PRIMARY KEY,acl_scope VARCHAR(32),metadata_json TEXT,source_id VARCHAR(64),source_version VARCHAR(64),content_hash VARCHAR(64)) ENGINE=InnoDB",
		`INSERT INTO rag_document VALUES('old-private','USER','{"acl_user_ids":["account:1"]}','7','old','oldhash'),('typed-private','USER','{"acl_identity_kind":"ACCOUNT_ID","acl_user_ids":["2"]}','7','new','newhash')`,
	}
	for _, statement := range statements {
		if _, err := db.Exec(statement); err != nil {
			t.Fatal(err)
		}
	}
	reader := "gr_" + strings.TrimPrefix(cfg.DBName, "go_hardening_test_")
	if _, err := db.Exec("CREATE USER '" + reader + "'@'%' IDENTIFIED BY 'synthetic-reader-password'"); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if _, err := db.Exec("DROP USER '" + reader + "'@'%'"); err != nil {
			t.Error(err)
		}
	})
	if _, err := db.Exec("GRANT SELECT ON " + identifier(cfg.DBName) + ".* TO '" + reader + "'@'%'"); err != nil {
		t.Fatal(err)
	}
	cfg.User, cfg.Passwd = reader, "synthetic-reader-password"
	host, port, err := net.SplitHostPort(cfg.Addr)
	if err != nil {
		t.Fatal(err)
	}
	target := Target{Host: host, Port: port, Database: cfg.DBName}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	snapshot, err := inventory(ctx, target, cfg.FormatDSN(), 100)
	if err != nil {
		t.Fatal(err)
	}
	if snapshot.Target.ServerUUID == "" || snapshot.Target.Database != cfg.DBName || len(snapshot.Tables) != 5 {
		t.Fatalf("wrong instance or incomplete table coverage: %#v", snapshot)
	}
	offense := rowsByTable(snapshot, "offense_record")[0]
	if offense.ID != "9007199254740993" || cell(offense, "offense_time") != "2026-12-31 01:30:00.123456" {
		t.Fatalf("MySQL original was shifted/rounded: %#v", offense)
	}
	feedback := rowsByTable(snapshot, "consultation_feedback")[0]
	if feedback.Cells["idempotency_key"] != nil || feedback.Cells["contact"] == nil || cell(feedback, "contact") != "" || cell(feedback, "content") != "证?" {
		t.Fatalf("NULL/empty/UTF-8 changed: %#v", feedback)
	}
	summary := summarize(snapshot)
	if summary["feedbackWithSingleAccountLedger"] != 0 || summary["feedbackOwnershipUnresolved"] != 1 || summary["ragUserMarkedShapeValid"] != 1 || summary["ragUserUnmarkedOrInvalid"] != 1 {
		t.Fatalf("current names/title were accepted as ownership: %#v", summary)
	}
	second, err := inventory(ctx, target, cfg.FormatDSN(), 100)
	if err != nil {
		t.Fatal(err)
	}
	for ti := range snapshot.Tables {
		for ri := range snapshot.Tables[ti].Rows {
			if snapshot.Tables[ti].Rows[ri].SHA256 != second.Tables[ti].Rows[ri].SHA256 {
				t.Fatal("inventory changed original data")
			}
		}
	}
	readerDB, err := sql.Open("mysql", cfg.FormatDSN())
	if err != nil {
		t.Fatal(err)
	}
	defer readerDB.Close()
	if _, err := readerDB.Exec("UPDATE offense_record SET offense_time='2026-12-31 09:30:00'"); err == nil {
		t.Fatal("inventory account unexpectedly has UPDATE authority")
	}
	wrong := target
	wrong.ServerUUID = "different-instance"
	if _, err := inventory(ctx, wrong, cfg.FormatDSN(), 100); err == nil {
		t.Fatal("wrong server UUID was accepted")
	}
	if _, err := inventory(ctx, target, cfg.FormatDSN(), 1); err == nil {
		t.Fatal("row limit produced a truncated snapshot")
	}
	base := t.TempDir()
	output := filepath.Join(base, "private-inventory")
	t.Setenv("GO_GOVERNANCE_READER_DSN", cfg.FormatDSN())
	if err := run([]string{"inventory", "--host", host, "--port", port, "--database", cfg.DBName, "--dsn-env", "GO_GOVERNANCE_READER_DSN", "--out", output}); err != nil {
		t.Fatal(err)
	}
	loaded, err := readSnapshot(filepath.Join(output, "inventory.json"))
	if err != nil {
		t.Fatal(err)
	}
	planPath := filepath.Join(output, "plan.json")
	if err := run([]string{"draft", "--snapshot", filepath.Join(output, "inventory.json"), "--out", planPath}); err != nil {
		t.Fatal(err)
	}
	var plan Plan
	if err := readJSON(planPath, &plan); err != nil {
		t.Fatal(err)
	}
	report, err := validatePlan(loaded, plan, output)
	if err != nil || report.Proposed != 0 || report.Unresolved < 3 || report.ReadyForExecution {
		t.Fatalf("local inventory gained repair authority: %#v %v", report, err)
	}
	if _, err := db.Exec("CREATE TABLE vehicle_information(vehicle_id BIGINT PRIMARY KEY) ENGINE=MyISAM"); err != nil {
		t.Fatal(err)
	}
	if _, err := inventory(ctx, target, cfg.FormatDSN(), 100); err == nil {
		t.Fatal("nontransactional table was called a consistent snapshot")
	}
}
