package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"final_assignment_backend_go/project/internal/domain"
)

func sampleSnapshot() Snapshot {
	snapshot := Snapshot{Format: 1, Target: Target{Host: "history.example", Port: "3306", Database: "traffic_history", ServerUUID: "verified-server"}, Columns: []Column{{Table: "offense_record", Name: "offense_time", DataType: "datetime"}}, Tables: []Table{
		{Name: "sys_user", PrimaryKey: "user_id", Count: 2, Rows: []Row{{ID: "1", Cells: map[string][]byte{"user_id": []byte("1"), "username": []byte("account:1")}}, {ID: "2", Cells: map[string][]byte{"user_id": []byte("2"), "username": []byte("alice")}}}},
		{Name: "offense_record", PrimaryKey: "offense_id", Count: 1, Rows: []Row{{ID: "9007199254740993", Cells: map[string][]byte{"offense_id": []byte("9007199254740993"), "offense_time": []byte("2026-12-31 01:30:00.123456"), "created_at": []byte("2026-12-31 01:30:00"), "nullable": nil, "empty": {}, "reason": []byte("完整原文证😀"), "binary": {0xff, 0x00}}}}},
		{Name: "consultation_feedback", PrimaryKey: "feedback_id", Count: 1, Rows: []Row{{ID: "7", Cells: map[string][]byte{"feedback_id": []byte("7"), "username": []byte("alice"), "content": []byte("original feedback")}}}},
		{Name: "rag_document", PrimaryKey: "id", Count: 1, Rows: []Row{{ID: "doc-1", Cells: map[string][]byte{"id": []byte("doc-1"), "acl_scope": []byte("USER"), "metadata_json": []byte(`{"acl_user_ids":["account:1"]}`)}}}},
	}}
	seal(&snapshot)
	return snapshot
}
func seal(snapshot *Snapshot) {
	for ti := range snapshot.Tables {
		for ri := range snapshot.Tables[ti].Rows {
			row := &snapshot.Tables[ti].Rows[ri]
			row.SHA256 = rowDigest(*row)
		}
	}
	snapshot.SHA256 = snapshotDigest(*snapshot)
}

func TestSnapshotPreservesRawNullEmptyUnicodeAndLargeIDs(t *testing.T) {
	original := sampleSnapshot()
	data, err := json.Marshal(original)
	if err != nil {
		t.Fatal(err)
	}
	var result Snapshot
	if err := json.Unmarshal(data, &result); err != nil {
		t.Fatal(err)
	}
	if err := validateSnapshot(result); err != nil {
		t.Fatal(err)
	}
	row := rowsByTable(result, "offense_record")[0]
	if row.ID != "9007199254740993" || row.Cells["nullable"] != nil || row.Cells["empty"] == nil || len(row.Cells["empty"]) != 0 || !bytes.Equal(row.Cells["reason"], []byte("完整原文证😀")) || !bytes.Equal(row.Cells["binary"], []byte{0xff, 0x00}) || cell(row, "offense_time") != "2026-12-31 01:30:00.123456" {
		t.Fatalf("inventory changed original bytes: %#v", row)
	}
}

func TestSnapshotTamperingAndDuplicateRowsAreRejected(t *testing.T) {
	snapshot := sampleSnapshot()
	snapshot.Tables[1].Rows[0].Cells["offense_time"] = []byte("2026-12-31 09:30:00.123456")
	snapshot.SHA256 = snapshotDigest(snapshot)
	if err := validateSnapshot(snapshot); err == nil {
		t.Fatal("changed original row passed its old hash")
	}
	snapshot = sampleSnapshot()
	snapshot.Tables[1].Rows = append(snapshot.Tables[1].Rows, snapshot.Tables[1].Rows[0])
	snapshot.Tables[1].Count = 2
	seal(&snapshot)
	if err := validateSnapshot(snapshot); err == nil {
		t.Fatal("duplicate original row passed")
	}
}

func TestExplicitTargetAndRemoteTransportCannotFallBack(t *testing.T) {
	target := Target{Host: "history.example", Port: "3306", Database: "traffic_history"}
	for _, dsn := range []string{"", "root:secret-value@tcp(127.0.0.1:3306)/traffic_history?tls=true", "root:secret-value@tcp(history.example:3306)/traffic?tls=true", "root:secret-value@tcp(history.example:3306)/traffic_history", "root:secret-value@tcp(history.example:3306)/traffic_history?tls=skip-verify"} {
		_, err := connectionConfig(target, dsn)
		if err == nil {
			t.Fatalf("accepted wrong or insecure target %q", dsn)
		}
		if strings.Contains(err.Error(), "secret-value") {
			t.Fatal("connection error exposed a credential")
		}
	}
	cfg, err := connectionConfig(target, "root:secret-value@tcp(history.example:3306)/traffic_history?tls=true&parseTime=true&multiStatements=true&sql_log_bin=0")
	if err != nil {
		t.Fatal(err)
	}
	if cfg.ParseTime || cfg.MultiStatements || cfg.Params["sql_log_bin"] != "" || cfg.Params["time_zone"] != "'+00:00'" {
		t.Fatal("inventory inherited unsafe/time-converting application options")
	}
	if _, err := connectionConfig(Target{}, "root:secret-value@tcp(127.0.0.1:3306)/traffic"); err == nil {
		t.Fatal("missing explicit target used application defaults")
	}
}

func TestDraftNeverInfersTimeOrOwnershipFromCurrentNames(t *testing.T) {
	snapshot := sampleSnapshot()
	plan := draft(snapshot)
	if len(plan.Entries) != 3 {
		t.Fatalf("expected time/feedback/RAG review candidates: %#v", plan.Entries)
	}
	for _, entry := range plan.Entries {
		if entry.Status != "needs-evidence" || entry.After != "" || len(entry.AccountIDs) != 0 || entry.Evidence != nil {
			t.Fatal("draft inferred a repair")
		}
	}
	report, err := validatePlan(snapshot, plan, t.TempDir())
	if err != nil || report.Unresolved != 3 || report.Proposed != 0 || report.ReadyForExecution || report.EvidenceAuthenticityVerified {
		t.Fatalf("unproved draft gained execution authority: %#v %v", report, err)
	}
	summary := summarize(snapshot)
	if summary["feedbackOwnershipUnresolved"] != 1 || summary["ragUserUnmarkedOrInvalid"] != 1 {
		t.Fatal("current alice/account:1 names were treated as provenance")
	}
}

func TestTechnicalTimestampAndDateCannotBeWallClockCorrections(t *testing.T) {
	for _, field := range []string{"created_at", "offense_time"} {
		snapshot := sampleSnapshot()
		if field == "offense_time" {
			snapshot.Columns[0].DataType = "timestamp"
			seal(&snapshot)
		}
		row := rowsByTable(snapshot, "offense_record")[0]
		plan := Plan{Format: 1, Target: snapshot.Target, SnapshotSHA256: snapshot.SHA256, Entries: []Entry{{Kind: "business-datetime", Table: "offense_record", RowID: row.ID, RowSHA256: row.SHA256, Column: field, Status: "needs-evidence"}}}
		if _, err := validatePlan(snapshot, plan, t.TempDir()); err == nil {
			t.Fatalf("technical/instant column %s was accepted", field)
		}
		if field == "offense_time" && len(draft(snapshot).Entries) != 2 {
			t.Fatal("draft emitted a mismatched TIMESTAMP as wall clock")
		}
	}
}

func TestProposedRepairStillRequiresSemanticReviewAndBackup(t *testing.T) {
	snapshot := sampleSnapshot()
	plan := draft(snapshot)
	plan.Entries = plan.Entries[:1]
	entry := &plan.Entries[0]
	entry.Status = "proposed"
	entry.After = "2026-12-31 09:30:00.123456"
	base := t.TempDir()
	proof := []byte("Original writer record for the specified instance/key/column; synthetic test fixture only.")
	if err := os.WriteFile(filepath.Join(base, "proof.txt"), proof, 0600); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(proof)
	entry.Evidence = &Evidence{File: "proof.txt", SHA256: hex.EncodeToString(sum[:]), SourceKind: "verified-writer-audit", RecordKey: entry.Table + "#" + entry.RowID + "#" + entry.Column, Statement: "Exact original local input and writer version await semantic review", Reviewer: "named-reviewer"}
	report, err := validatePlan(snapshot, plan, base)
	if err != nil || report.Proposed != 1 || !report.ReadyForStructuralReview || report.ReadyForExecution || report.EvidenceAuthenticityVerified || len(report.RequiredNextChecks) != 3 {
		t.Fatalf("file hash was treated as proof/backup: %#v %v", report, err)
	}
	entry.Evidence.SourceKind = "current-username"
	if _, err := validatePlan(snapshot, plan, base); err == nil {
		t.Fatal("current username was accepted as provenance")
	}
	entry.Evidence.SourceKind = "verified-writer-audit"
	entry.Evidence.SHA256 = strings.Repeat("0", 64)
	if _, err := validatePlan(snapshot, plan, base); err == nil {
		t.Fatal("changed evidence file was accepted")
	}
}

func TestPlanCannotChangeTargetOrOriginalRowOrImplyUnknownRepair(t *testing.T) {
	snapshot := sampleSnapshot()
	for _, change := range []func(*Plan){func(p *Plan) { p.Target.ServerUUID = "different-server" }, func(p *Plan) { p.Entries[0].RowSHA256 = "changed" }, func(p *Plan) { p.Entries[0].After = "2026-12-31 09:30:00" }, func(p *Plan) { p.Entries = append(p.Entries, p.Entries[0]) }, func(p *Plan) { p.Entries[0].Kind = "execute-sql" }} {
		plan := draft(snapshot)
		change(&plan)
		if _, err := validatePlan(snapshot, plan, t.TempDir()); err == nil {
			t.Fatal("invalid target/original/unproved plan was accepted")
		}
	}
}

func TestProgressTitleDoesNotProveBusinessCommandOrigin(t *testing.T) {
	ordinary := Row{ID: "1", Cells: map[string][]byte{"request_url": []byte("/api/progress"), "business_type": []byte("FEEDBACK_CREATE"), "go_generation": []byte("0")}}
	if originReviewKind(ordinary) != "" {
		t.Fatal("user-supplied title was treated as command provenance")
	}
	ordinary.Cells["request_url"] = []byte("/api/feedback")
	if originReviewKind(ordinary) != "" {
		t.Fatal("known feedback command became editable progress")
	}
	ordinary.Cells["request_url"] = []byte("/api/progress")
	ordinary.Cells["go_generation"] = []byte("1")
	if originReviewKind(ordinary) != "progress-conflict" {
		t.Fatal("managed claim metadata was ignored")
	}
}

func TestNewOutputCannotOverwriteExistingEvidence(t *testing.T) {
	base := t.TempDir()
	path := filepath.Join(base, "inventory.json")
	if err := writeJSONNew(path, sampleSnapshot()); err != nil {
		t.Fatal(err)
	}
	before, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	if err := writeJSONNew(path, map[string]any{"replace": true}); err == nil {
		t.Fatal("existing evidence was overwritten")
	}
	after, err := os.ReadFile(path)
	if err != nil || !bytes.Equal(before, after) {
		t.Fatal("existing evidence changed")
	}
	if err := newPrivateDirectory(base); err == nil {
		t.Fatal("existing directory permissions were changed")
	}
	if err := newPrivateDirectory(filepath.Join(base, "private")); err != nil {
		t.Fatal(err)
	}
}

func TestCLIHasNoDatabaseOrIndexWriteCommand(t *testing.T) {
	for _, command := range []string{"apply", "rollback", "migrate", "reindex"} {
		if err := run([]string{command}); err == nil {
			t.Fatalf("unexpected write command %s", command)
		}
	}
}

func TestDraftReportsContradictoryAndUnknownProgressOrigins(t *testing.T) {
	snapshot := sampleSnapshot()
	snapshot.Tables = append(snapshot.Tables, Table{Name: "sys_request_history", PrimaryKey: "id", Count: 3, Rows: []Row{
		{ID: "1", Cells: map[string][]byte{"id": []byte("1"), "request_url": []byte("/api/progress"), "go_generation": []byte("1")}},
		{ID: "2", Cells: map[string][]byte{"id": []byte("2"), "request_url": []byte("/api/payments_fake"), "go_generation": []byte("0")}},
		{ID: "3", Cells: map[string][]byte{"id": []byte("3"), "request_url": []byte("/api/progress"), "business_type": []byte("FEEDBACK_CREATE"), "go_generation": []byte("0")}},
	}})
	seal(&snapshot)
	plan := draft(snapshot)
	byID := map[string]Entry{}
	for _, entry := range plan.Entries {
		if entry.Table == "sys_request_history" {
			byID[entry.RowID] = entry
		}
	}
	if len(byID) != 2 || byID["1"].Kind != "progress-conflict" || byID["2"].Kind != "progress-origin" {
		t.Fatalf("contradictory/unknown origins disappeared from review: %#v", byID)
	}
	if _, err := validatePlan(snapshot, plan, t.TempDir()); err != nil {
		t.Fatalf("unresolved conflict inventory rejected: %v", err)
	}
	summary := summarize(snapshot)
	if summary["progressOriginConflicts"] != 1 || summary["progressOriginUnknown"] != 1 {
		t.Fatalf("origin conflicts not disclosed: %#v", summary)
	}
	for index := range plan.Entries {
		if plan.Entries[index].Kind == "progress-conflict" {
			plan.Entries[index].Status = "proposed"
			plan.Entries[index].After = "/api/progress"
		}
	}
	if _, err := validatePlan(snapshot, plan, t.TempDir()); err == nil {
		t.Fatal("contradictory managed row became editable progress")
	}
}

func TestPlanKindCannotOverrideOriginalProgressConflict(t *testing.T) {
	snapshot := sampleSnapshot()
	snapshot.Tables = append(snapshot.Tables, Table{Name: "sys_request_history", PrimaryKey: "id", Count: 1, Rows: []Row{{ID: "42", Cells: map[string][]byte{"id": []byte("42"), "request_url": []byte("/legacy/progress"), "record_kind": []byte("PROGRESS"), "go_generation": []byte("0")}}}})
	seal(&snapshot)
	plan := draft(snapshot)
	var entry Entry
	for _, item := range plan.Entries {
		if item.Table == "sys_request_history" {
			entry = item
		}
	}
	if entry.Kind != "progress-conflict" {
		t.Fatalf("original conflict not recorded: %#v", entry)
	}
	entry.Kind = "progress-origin"
	entry.Status = "proposed"
	entry.After = "/api/progress"
	base := t.TempDir()
	proof := []byte("Synthetic original request material; changing plan kind must not hide contradictory stored origin.")
	if err := os.WriteFile(filepath.Join(base, "proof.txt"), proof, 0600); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(proof)
	entry.Evidence = &Evidence{File: "proof.txt", SHA256: hex.EncodeToString(sum[:]), SourceKind: "original-request", RecordKey: "sys_request_history#42#request_url", Statement: "synthetic request statement", Reviewer: "named-reviewer"}
	plan.Entries = []Entry{entry}
	if _, err := validatePlan(snapshot, plan, base); err == nil {
		t.Fatal("untrusted plan kind overrode original progress conflict")
	}
}

func TestCommandRouteShapesDoNotHideUnregisteredPaths(t *testing.T) {
	for _, path := range []string{"/api/payments_fake", "/api/payments/status", "/api/payments/1/reviews", "/api/appeals/reviews", "/api/appeals/1/status"} {
		if knownCommandPath(path) {
			t.Errorf("unregistered command path disappeared from review: %s", path)
		}
	}
	for _, path := range []string{"/api/payments", "/api/payments/1", "/api/payments/1/status", "/api/appeals", "/api/appeals/1", "/api/appeals/1/reviews", "/api/feedback"} {
		if !knownCommandPath(path) {
			t.Errorf("canonical command path unrecognized: %s", path)
		}
	}
}

func TestInventoryCoversActualDomainAuditTables(t *testing.T) {
	for _, name := range []string{(domain.LoginLog{}).TableName(), (domain.OperationLog{}).TableName(), (domain.SystemLogs{}).TableName()} {
		if _, ok := selectedColumns[name]; !ok {
			t.Errorf("actual domain audit table excluded: %s", name)
		}
		if len(businessTimes[name]) == 0 {
			t.Errorf("audit business time excluded: %s", name)
		}
	}
}

func TestSnapshotPreservesNonUTF8SystemTimezoneMetadata(t *testing.T) {
	raw := []byte{0xd6, 0xd0, 0xb9, 0xfa, 0xb1, 0xea, 0xd7, 0xbc, 0xca, 0xb1, 0xbc, 0xe4}
	payload, err := json.Marshal(map[string]any{"format": 1, "systemTimeZone": "HEX:" + hex.EncodeToString(raw), "systemTimeZoneRaw": raw})
	if err != nil {
		t.Fatal(err)
	}
	var snapshot Snapshot
	if err := json.Unmarshal(payload, &snapshot); err != nil {
		t.Fatal(err)
	}
	data, err := json.Marshal(snapshot)
	if err != nil {
		t.Fatal(err)
	}
	var result map[string]json.RawMessage
	if err := json.Unmarshal(data, &result); err != nil {
		t.Fatal(err)
	}
	var stored []byte
	if err := json.Unmarshal(result["systemTimeZoneRaw"], &stored); err != nil || !bytes.Equal(raw, stored) {
		t.Fatalf("server timezone bytes were lost: %v %x", err, stored)
	}
}

func TestFingerprintCommandRequiresExplicitPrivateTarget(t *testing.T) {
	t.Setenv("GO_MISSING_FINGERPRINT_DSN", "")
	err := run([]string{"fingerprint", "--host", "127.0.0.1", "--port", "3306", "--database", "traffic", "--dsn-env", "GO_MISSING_FINGERPRINT_DSN", "--out", filepath.Join(t.TempDir(), "fingerprint.json")})
	if err == nil || !strings.Contains(err.Error(), "private DSN environment variable is empty") {
		t.Fatalf("fingerprint did not enforce the private target boundary: %v", err)
	}
}
