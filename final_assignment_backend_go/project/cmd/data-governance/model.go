package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"strings"
	"unicode/utf8"
)

type Target struct {
	Host       string `json:"host"`
	Port       string `json:"port"`
	Database   string `json:"database"`
	ServerUUID string `json:"serverUuid"`
}
type Column struct {
	Table      string `json:"table"`
	Name       string `json:"name"`
	DataType   string `json:"dataType"`
	ColumnType string `json:"columnType"`
	Nullable   string `json:"nullable"`
	Key        string `json:"key"`
}
type Row struct {
	ID string `json:"id"`
	// JSON encodes bytes as base64. NULL is null and an empty SQL value is "".
	// Original bytes never pass through time.Time or JSON floating-point numbers.
	Cells  map[string][]byte `json:"cells"`
	SHA256 string            `json:"sha256"`
}
type Table struct {
	Name       string `json:"name"`
	PrimaryKey string `json:"primaryKey"`
	Count      int64  `json:"count"`
	Rows       []Row  `json:"rows"`
}
type Snapshot struct {
	Format            int      `json:"format"`
	Target            Target   `json:"target"`
	CreatedAt         string   `json:"createdAt"`
	ServerVersion     string   `json:"serverVersion"`
	SessionTimeZone   string   `json:"sessionTimeZone"`
	SystemTimeZone    string   `json:"systemTimeZone"`
	SystemTimeZoneRaw []byte   `json:"systemTimeZoneRaw,omitempty"`
	SQLMode           string   `json:"sqlMode"`
	Columns           []Column `json:"columns"`
	Tables            []Table  `json:"tables"`
	MissingTables     []string `json:"missingTables"`
	SHA256            string   `json:"sha256"`
}

// All technical timestamp fields are read-only observations. Only these named
// business DATETIME columns may appear in a proposed wall-clock correction.
var businessTimes = map[string][]string{
	"offense_record":      {"offense_time", "notification_time", "process_time"},
	"appeal_record":       {"appeal_time", "acceptance_time", "process_time"},
	"payment_record":      {"payment_time", "refund_time"},
	"deduction_record":    {"deduction_time", "approval_time", "restore_time"},
	"appeal_review":       {"review_time"},
	"sys_user":            {"last_login_time"},
	"audit_login_log":     {"login_time", "logout_time"},
	"audit_operation_log": {"operation_time"},
	"sys_backup_restore":  {"backup_time", "restore_time"},
}

var selectedColumns = map[string][]string{
	"sys_user":              {"user_id", "username", "status", "deleted_at", "created_at", "created_time", "modified_time", "last_login_time", "account_expiry_date"},
	"driver_information":    {"driver_id", "auth_user_id", "status", "deleted_at", "birthdate", "first_license_date", "issue_date", "expiry_date", "created_at", "updated_at"},
	"vehicle_information":   {"vehicle_id", "driver_id", "first_registration_date", "registration_date", "inspection_expiry_date", "insurance_expiry_date", "created_at", "updated_at", "deleted_at"},
	"offense_record":        {"offense_id", "driver_id", "offense_time", "notification_time", "process_time", "created_at", "updated_at", "created_by", "updated_by", "deleted_at"},
	"appeal_record":         {"appeal_id", "driver_id", "offense_id", "appeal_time", "acceptance_time", "process_time", "rejection_reason", "created_at", "updated_at", "created_by", "updated_by", "deleted_at"},
	"fine_record":           {"fine_id", "driver_id", "offense_id", "fine_date", "payment_deadline", "payment_status", "total_amount", "paid_amount", "unpaid_amount", "created_at", "updated_at", "deleted_at"},
	"payment_record":        {"payment_id", "fine_id", "driver_id", "payment_time", "refund_time", "payment_status", "payment_amount", "refund_amount", "version", "created_at", "updated_at", "deleted_at"},
	"deduction_record":      {"deduction_id", "driver_id", "offense_id", "deduction_time", "approval_time", "restore_time", "created_at", "updated_at", "deleted_at"},
	"appeal_review":         {"review_id", "appeal_id", "review_time", "created_at", "updated_at"},
	"audit_login_log":       {"log_id", "user_id", "username", "login_time", "logout_time", "created_at", "updated_at"},
	"audit_operation_log":   {"log_id", "user_id", "username", "module", "business_type", "business_id", "operation_type", "operation_time", "created_at", "updated_at"},
	"sys_backup_restore":    {"backup_id", "backup_time", "restore_time", "created_at", "updated_at"},
	"consultation_feedback": {"feedback_id", "username", "feedback_type", "content", "contact", "status", "idempotency_key", "created_at"},
	"sys_request_history":   {"id", "idempotency_key", "request_method", "request_url", "request_params", "business_type", "business_id", "business_status", "user_id", "created_at", "updated_at", "deleted_at", "go_generation", "record_kind"},
	"rag_document":          {"id", "source_type", "source_table", "source_id", "source_version", "content_hash", "status", "acl_scope", "metadata_json", "created_at", "updated_at", "indexed_at"},
	"rag_chunk":             {"id", "document_id", "content_hash", "status", "embedding_hash", "processing_generation", "created_at", "updated_at"},
	"rag_embedding_task":    {"id", "chunk_id", "task_key", "status", "processing_generation", "lease_owner", "lease_until", "next_retry_at", "created_at", "updated_at"},
}

func digest(value any) string {
	data, err := json.Marshal(value)
	if err != nil {
		panic(err)
	} // Only the concrete JSON types in this command reach here.
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:])
}
func rowDigest(row Row) string                { row.SHA256 = ""; return digest(row) }
func snapshotDigest(snapshot Snapshot) string { snapshot.SHA256 = ""; return digest(snapshot) }

func readSnapshot(path string) (Snapshot, error) {
	var snapshot Snapshot
	if err := readJSON(path, &snapshot); err != nil {
		return snapshot, err
	}
	return snapshot, validateSnapshot(snapshot)
}
func validateSnapshot(snapshot Snapshot) error {
	if snapshot.Format != 1 || snapshot.Target.Host == "" || snapshot.Target.Port == "" || snapshot.Target.Database == "" || snapshot.Target.ServerUUID == "" {
		return errors.New("inventory is missing format or explicit instance identity")
	}
	if snapshot.SHA256 != snapshotDigest(snapshot) {
		return errors.New("inventory hash mismatch")
	}
	seenTables := map[string]bool{}
	for _, table := range snapshot.Tables {
		if _, ok := selectedColumns[table.Name]; !ok || seenTables[table.Name] || table.PrimaryKey == "" || int64(len(table.Rows)) != table.Count {
			return fmt.Errorf("invalid or incomplete inventory table %s", table.Name)
		}
		seenTables[table.Name] = true
		seenRows := map[string]bool{}
		for _, row := range table.Rows {
			if row.ID == "" || !utf8.ValidString(row.ID) || string(row.Cells[table.PrimaryKey]) != row.ID || seenRows[row.ID] || row.SHA256 != rowDigest(row) {
				return fmt.Errorf("invalid original row in %s", table.Name)
			}
			seenRows[row.ID] = true
		}
	}
	return nil
}

func canonicalID(value string) bool {
	id, err := strconv.ParseUint(value, 10, 64)
	return err == nil && id > 0 && strconv.FormatUint(id, 10) == value
}
func cell(row Row, name string) string { return string(row.Cells[name]) }
func rowsByTable(snapshot Snapshot, name string) []Row {
	for _, table := range snapshot.Tables {
		if table.Name == name {
			return table.Rows
		}
	}
	return nil
}
func contains(values []string, value string) bool {
	for _, item := range values {
		if item == value {
			return true
		}
	}
	return false
}

func summarize(snapshot Snapshot) map[string]any {
	feedbackLinked, feedbackUnresolved := 0, 0
	ledgerOwners := map[string]map[string]bool{}
	for _, history := range rowsByTable(snapshot, "sys_request_history") {
		id, owner := cell(history, "business_id"), cell(history, "user_id")
		if id != "" && cell(history, "business_type") == "FEEDBACK_CREATE" && cell(history, "business_status") == "SUCCESS" && cell(history, "request_method") == "POST" && cell(history, "request_url") == "/api/feedback" && canonicalID(owner) {
			if ledgerOwners[id] == nil {
				ledgerOwners[id] = map[string]bool{}
			}
			ledgerOwners[id][owner] = true
		}
	}
	for _, feedback := range rowsByTable(snapshot, "consultation_feedback") {
		if len(ledgerOwners[feedback.ID]) == 1 {
			feedbackLinked++
		} else {
			feedbackUnresolved++
		}
	}
	ragUnmarked, ragMarked, ragMalformed := 0, 0, 0
	for _, document := range rowsByTable(snapshot, "rag_document") {
		if strings.ToUpper(cell(document, "acl_scope")) != "USER" {
			continue
		}
		var metadata map[string]any
		if json.Unmarshal(document.Cells["metadata_json"], &metadata) != nil {
			ragMalformed++
			continue
		}
		if _, ok := typedAccountMetadata(document.Cells["metadata_json"]); ok {
			ragMarked++
		} else {
			ragUnmarked++
		}
	}
	var schemaGaps []string
	progressConflicts, progressUnknown, protectedUnknown := 0, 0, 0
	for _, history := range rowsByTable(snapshot, "sys_request_history") {
		switch originReviewKind(history) {
		case "progress-conflict":
			progressConflicts++
		case "protected-origin":
			protectedUnknown++
		case "progress-origin":
			progressUnknown++
		}
	}
	for _, table := range snapshot.Tables {
		for _, column := range businessTimes[table.Name] {
			if actualColumnType(snapshot, table.Name, column) != "datetime" {
				schemaGaps = append(schemaGaps, table.Name+"."+column+": expected business DATETIME")
			}
		}
		for _, column := range calendarDates[table.Name] {
			if actualColumnType(snapshot, table.Name, column) != "date" {
				schemaGaps = append(schemaGaps, table.Name+"."+column+": expected calendar DATE")
			}
		}
	}
	return map[string]any{"target": snapshot.Target, "snapshotSha256": snapshot.SHA256, "feedbackWithSingleAccountLedger": feedbackLinked, "feedbackOwnershipUnresolved": feedbackUnresolved, "ragUserMarkedShapeValid": ragMarked, "ragUserUnmarkedOrInvalid": ragUnmarked, "ragMetadataMalformed": ragMalformed, "progressOriginConflicts": progressConflicts, "progressOriginUnknown": progressUnknown, "progressProtectedOriginUnknown": protectedUnknown, "schemaGaps": schemaGaps, "missingTables": snapshot.MissingTables, "classificationIsEvidenceOnly": true, "readyForExecution": false, "note": "A linked ledger or metadata marker alone does not prove historical provenance; candidates are not proven defects. No time offset or ownership change is inferred."}
}

func actualColumnType(snapshot Snapshot, table, name string) string {
	for _, column := range snapshot.Columns {
		if column.Table == table && column.Name == name {
			return column.DataType
		}
	}
	return ""
}
