package main

import (
	"context"
	"database/sql"
	"net"
	"strings"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	mysql "github.com/go-sql-driver/mysql"
)

func TestFullFingerprintKeepsAllDataAndCompleteDefinitions(t *testing.T) {
	dsn := mysqltest.DSN(t) // Explicit disposable server; never the native traffic DB.
	cfg, err := mysql.ParseDSN(dsn)
	if err != nil {
		t.Fatal(err)
	}
	db, err := sql.Open("mysql", dsn)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	for _, statement := range []string{
		"CREATE TABLE sample(id BIGINT PRIMARY KEY, original VARCHAR(500) COMMENT 'original comment', CONSTRAINT sample_length CHECK (CHAR_LENGTH(original)<=500)) ENGINE=InnoDB COMMENT='table attributes'",
		"CREATE TABLE duplicates(original VARCHAR(500)) ENGINE=InnoDB",
		"INSERT INTO duplicates VALUES ('same'),('same')",
		"CREATE VIEW sample_view AS SELECT id, original FROM sample",
		"CREATE PROCEDURE sample_procedure(IN input_id BIGINT) SQL SECURITY INVOKER READS SQL DATA SELECT original FROM sample WHERE id=input_id",
		"CREATE TRIGGER sample_trigger BEFORE INSERT ON sample FOR EACH ROW SET NEW.original=COALESCE(NEW.original,'trigger default')",
	} {
		if _, err := db.Exec(statement); err != nil {
			t.Fatal(err)
		}
	}
	host, port, err := net.SplitHostPort(cfg.Addr)
	if err != nil {
		t.Fatal(err)
	}
	target := Target{Host: host, Port: port, Database: cfg.DBName}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	before, err := fingerprint(ctx, target, dsn, 100)
	if err != nil {
		t.Fatal(err)
	}
	for key, fields := range map[string][]string{
		"TABLE#sample":               {"Create Table"},
		"VIEW#sample_view":           {"Create View", "character_set_client", "collation_connection"},
		"PROCEDURE#sample_procedure": {"Create Procedure", "sql_mode", "Database Collation"},
		"TRIGGER#sample_trigger":     {"SQL Original Statement", "sql_mode", "Created"},
	} {
		for _, field := range fields {
			if len(before.Definitions[key][field]) == 0 {
				t.Fatalf("complete DDL metadata omitted: %s.%s", key, field)
			}
		}
	}
	if text := string(before.Definitions["TABLE#sample"]["Create Table"]); !strings.Contains(text, "original comment") || !strings.Contains(text, "sample_length") || !strings.Contains(text, "table attributes") {
		t.Fatal("comments/check/table options were omitted from full DDL")
	}
	if text := string(before.Definitions["PROCEDURE#sample_procedure"]["Create Procedure"]); !strings.Contains(text, "DEFINER") || !strings.Contains(text, "IN input_id BIGINT") || !strings.Contains(text, "SQL SECURITY INVOKER") {
		t.Fatal("routine definer/parameters/security were omitted")
	}
	if _, err := db.Exec("INSERT INTO duplicates VALUES ('same')"); err != nil {
		t.Fatal(err)
	}
	after, err := fingerprint(ctx, target, dsn, 100)
	if err != nil {
		t.Fatal(err)
	}
	if before.Tables[0].Name != "duplicates" || before.Tables[0].Data.Count != 2 || after.Tables[0].Data.Count != 3 || before.Tables[0].Data.SHA256 == after.Tables[0].Data.SHA256 {
		t.Fatal("identical duplicate rows were lost from the full data fingerprint")
	}
	reader := "gf_" + strings.TrimPrefix(cfg.DBName, "go_hardening_test_")
	if _, err := db.Exec("CREATE USER '" + reader + "'@'%' IDENTIFIED BY 'synthetic-reader-password'"); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() {
		if _, err := db.Exec("DROP USER '" + reader + "'@'%'"); err != nil {
			t.Error(err)
		}
	})
	if _, err := db.Exec("GRANT SELECT, SHOW VIEW, TRIGGER ON " + identifier(cfg.DBName) + ".* TO '" + reader + "'@'%'"); err != nil {
		t.Fatal(err)
	}
	// EXECUTE exposes the routine's name to information_schema, while its body
	// remains unreadable without SHOW_ROUTINE or the defining account's rights.
	if _, err := db.Exec("GRANT EXECUTE ON PROCEDURE " + identifier(cfg.DBName) + ".sample_procedure TO '" + reader + "'@'%'"); err != nil {
		t.Fatal(err)
	}
	cfg.User, cfg.Passwd = reader, "synthetic-reader-password"
	if _, err := fingerprint(ctx, target, cfg.FormatDSN(), 100); err == nil {
		t.Fatal("unreadable routine definition was accepted as a complete DDL fingerprint")
	}
}
