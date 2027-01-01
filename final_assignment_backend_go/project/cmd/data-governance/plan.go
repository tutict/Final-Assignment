package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

type Evidence struct {
	File       string `json:"file"`
	SHA256     string `json:"sha256"`
	SourceKind string `json:"sourceKind"`
	RecordKey  string `json:"recordKey"`
	Statement  string `json:"statement"`
	Reviewer   string `json:"reviewer"`
}
type Entry struct {
	Kind       string    `json:"kind"`
	Table      string    `json:"table"`
	RowID      string    `json:"rowId"`
	RowSHA256  string    `json:"rowSha256"`
	Column     string    `json:"column,omitempty"`
	Status     string    `json:"status"`
	After      string    `json:"after,omitempty"`
	AccountIDs []string  `json:"accountIds,omitempty"`
	Evidence   *Evidence `json:"evidence,omitempty"`
}
type Plan struct {
	Format         int     `json:"format"`
	Target         Target  `json:"target"`
	SnapshotSHA256 string  `json:"snapshotSha256"`
	Entries        []Entry `json:"entries"`
}
type Validation struct {
	Proposed                     int      `json:"proposed"`
	Unresolved                   int      `json:"unresolved"`
	ReadyForStructuralReview     bool     `json:"readyForStructuralReview"`
	ReadyForExecution            bool     `json:"readyForExecution"`
	EvidenceAuthenticityVerified bool     `json:"evidenceAuthenticityVerified"`
	RequiredNextChecks           []string `json:"requiredNextChecks"`
}

var calendarDates = map[string][]string{
	"sys_user":            {"account_expiry_date"},
	"driver_information":  {"birthdate", "first_license_date", "issue_date", "expiry_date"},
	"vehicle_information": {"first_registration_date", "registration_date", "inspection_expiry_date", "insurance_expiry_date"},
	"fine_record":         {"fine_date", "payment_deadline"},
}
var wallPattern = regexp.MustCompile(`^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(\.\d{1,6})?$`)
var knownCommandRoute = regexp.MustCompile(`^/api/payments(/[1-9][0-9]*(/status)?)?$|^/api/appeals(/[1-9][0-9]*(/reviews)?)?$|^/api/payments/driver/[1-9][0-9]*$|^/api/workflow/(payments|appeals)/[1-9][0-9]*/events/[A-Z_]+$`)

func draft(snapshot Snapshot) Plan {
	plan := Plan{Format: 1, Target: snapshot.Target, SnapshotSHA256: snapshot.SHA256, Entries: []Entry{}}
	for _, table := range snapshot.Tables {
		for _, row := range table.Rows {
			add := func(kind, column string) {
				plan.Entries = append(plan.Entries, Entry{Kind: kind, Table: table.Name, RowID: row.ID, RowSHA256: row.SHA256, Column: column, Status: "needs-evidence"})
			}
			for _, column := range businessTimes[table.Name] {
				if row.Cells[column] != nil && actualColumnType(snapshot, table.Name, column) == "datetime" {
					add("business-datetime", column)
				}
			}
			for _, column := range calendarDates[table.Name] {
				if row.Cells[column] != nil && actualColumnType(snapshot, table.Name, column) == "date" {
					add("calendar-date", column)
				}
			}
			if table.Name == "consultation_feedback" {
				add("feedback-owner", "")
			}
			if table.Name == "rag_document" && strings.ToUpper(cell(row, "acl_scope")) == "USER" {
				add("rag-owner", "")
			}
			if table.Name == "sys_request_history" {
				if kind := originReviewKind(row); kind != "" {
					add(kind, "request_url")
				}
			}
		}
	}
	return plan
}

func managedMetadata(row Row) bool {
	if cell(row, "record_kind") == "LEDGER" || cell(row, "go_generation") != "" && cell(row, "go_generation") != "0" {
		return true
	}
	return false
}

func knownCommandPath(path string) bool {
	return path == "/api/feedback" || knownCommandRoute.MatchString(path)
}
func progressConflict(row Row) bool {
	path := cell(row, "request_url")
	return path == "/api/progress" && managedMetadata(row) || path != "/api/progress" && cell(row, "record_kind") == "PROGRESS"
}

// The original stored row determines the category in both draft and validation.
func originReviewKind(row Row) string {
	if progressConflict(row) {
		return "progress-conflict"
	}
	if cell(row, "request_url") == "/api/progress" || knownCommandPath(cell(row, "request_url")) {
		return ""
	}
	if managedMetadata(row) {
		return "protected-origin"
	}
	return "progress-origin"
}

func validatePlan(snapshot Snapshot, plan Plan, base string) (Validation, error) {
	report := Validation{RequiredNextChecks: []string{"semantic provenance review against trusted original records", "specified-target full backup and independent restoration", "isolated repair/rollback rehearsal and live index verification when applicable"}}
	if err := validateSnapshot(snapshot); err != nil {
		return report, err
	}
	if plan.Format != 1 || plan.Target != snapshot.Target || plan.SnapshotSHA256 != snapshot.SHA256 {
		return report, errors.New("plan is not bound to this inventory and exact instance/database")
	}
	rows := map[string]Row{}
	accounts := map[string]bool{}
	for _, table := range snapshot.Tables {
		for _, row := range table.Rows {
			rows[table.Name+"#"+row.ID] = row
			if table.Name == "sys_user" && canonicalID(row.ID) {
				accounts[row.ID] = true
			}
		}
	}
	seen := map[string]bool{}
	for _, entry := range plan.Entries {
		key := entry.Table + "#" + entry.RowID + "#" + entry.Column
		if seen[key] {
			return report, fmt.Errorf("duplicate plan entry %s", key)
		}
		seen[key] = true
		row, ok := rows[entry.Table+"#"+entry.RowID]
		if !ok || row.SHA256 != entry.RowSHA256 {
			return report, fmt.Errorf("plan original row/hash does not match %s", key)
		}
		columnType := ""
		for _, column := range snapshot.Columns {
			if column.Table == entry.Table && column.Name == entry.Column {
				columnType = column.DataType
			}
		}
		switch entry.Kind {
		case "business-datetime":
			if !contains(businessTimes[entry.Table], entry.Column) || columnType != "datetime" || row.Cells[entry.Column] == nil {
				return report, fmt.Errorf("not an observed business DATETIME: %s", key)
			}
		case "calendar-date":
			if !contains(calendarDates[entry.Table], entry.Column) || columnType != "date" || row.Cells[entry.Column] == nil {
				return report, fmt.Errorf("not an observed calendar DATE: %s", key)
			}
		case "feedback-owner":
			if entry.Table != "consultation_feedback" || entry.Column != "" {
				return report, errors.New("feedback ownership must target its original feedback row")
			}
		case "rag-owner":
			if entry.Table != "rag_document" || entry.Column != "" || strings.ToUpper(cell(row, "acl_scope")) != "USER" {
				return report, errors.New("RAG ownership is limited to original USER documents")
			}
		case "progress-origin", "progress-conflict", "protected-origin":
			if entry.Table != "sys_request_history" || entry.Column != "request_url" || entry.Kind != originReviewKind(row) {
				return report, errors.New("plan origin category does not match the original stored row")
			}
		default:
			return report, fmt.Errorf("unsupported governance kind %s", entry.Kind)
		}
		if entry.Status == "needs-evidence" {
			if entry.After != "" || len(entry.AccountIDs) != 0 || entry.Evidence != nil {
				return report, errors.New("unresolved entries cannot contain an implied repair")
			}
			report.Unresolved++
			continue
		}
		if entry.Status != "proposed" {
			return report, errors.New("status must be needs-evidence or proposed; the tool does not approve repairs")
		}
		if entry.Kind == "progress-conflict" || entry.Kind == "protected-origin" {
			return report, errors.New("a protected/conflicting ledger origin cannot be changed to editable progress by this plan")
		}
		if entry.Column != "" {
			if _, exists := row.Cells[entry.Column]; !exists {
				return report, errors.New("a proposal cannot update a column absent from the original row")
			}
		}
		if err := checkEvidence(entry, base, key); err != nil {
			return report, err
		}
		if entry.Kind == "feedback-owner" || entry.Kind == "rag-owner" {
			if entry.After != "" {
				return report, errors.New("ownership proposals cannot contain unrelated column values")
			}
		} else if len(entry.AccountIDs) != 0 {
			return report, errors.New("time/progress proposals cannot contain ownership changes")
		}
		switch entry.Kind {
		case "business-datetime":
			if !wallPattern.MatchString(entry.After) {
				return report, errors.New("a proposed wall-clock value must be an exact SQL datetime, not an inferred offset")
			}
			if _, err := time.Parse("2006-01-02 15:04:05.999999", entry.After); err != nil {
				return report, err
			}
		case "calendar-date":
			parsed, err := time.Parse("2006-01-02", entry.After)
			if err != nil || parsed.Format("2006-01-02") != entry.After {
				return report, errors.New("a proposed calendar value must be an exact original YYYY-MM-DD")
			}
		case "feedback-owner", "rag-owner":
			if len(entry.AccountIDs) == 0 || entry.Kind == "feedback-owner" && len(entry.AccountIDs) != 1 {
				return report, errors.New("a proposed owner requires explicit account IDs")
			}
			seenIDs := map[string]bool{}
			for _, id := range entry.AccountIDs {
				if !canonicalID(id) || !accounts[id] || seenIDs[id] {
					return report, errors.New("owner ID is not a unique, known canonical account ID")
				}
				seenIDs[id] = true
			}
			if entry.Kind == "feedback-owner" {
				for _, history := range rowsByTable(snapshot, "sys_request_history") {
					if cell(history, "request_url") == "/api/feedback" && cell(history, "business_type") == "FEEDBACK_CREATE" && cell(history, "business_status") == "SUCCESS" && cell(history, "business_id") == row.ID && canonicalID(cell(history, "user_id")) && !seenIDs[cell(history, "user_id")] {
						return report, errors.New("proposed feedback owner conflicts with an existing account ledger; resolve the original evidence conflict first")
					}
				}
			} else if originalIDs, ok := typedAccountMetadata(row.Cells["metadata_json"]); ok {
				for _, id := range originalIDs {
					if !seenIDs[id] {
						return report, errors.New("proposed RAG owner conflicts with existing typed ACL; resolve original authorization evidence first")
					}
				}
			}
		case "progress-origin":
			if entry.After != "/api/progress" {
				return report, errors.New("verified ordinary progress must have the exact original /api/progress path")
			}
		}
		report.Proposed++
	}
	report.ReadyForStructuralReview = true
	return report, nil
}

func checkEvidence(entry Entry, base, key string) error {
	evidence := entry.Evidence
	if evidence == nil || evidence.RecordKey != key || strings.TrimSpace(evidence.Statement) == "" || strings.TrimSpace(evidence.Reviewer) == "" {
		return errors.New("a proposal needs a record-bound original evidence statement and named reviewer")
	}
	if !contains([]string{"original-request", "original-backup-record", "verified-writer-audit", "verified-document-authorization"}, evidence.SourceKind) {
		return errors.New("current username, current driver joins or fixed timezone assumptions are not accepted provenance")
	}
	path := evidence.File
	if !filepath.IsAbs(path) {
		path = filepath.Join(base, path)
	}
	file, err := os.Open(path)
	if err != nil {
		return err
	}
	defer file.Close()
	hash := sha256.New()
	if _, err := io.Copy(hash, file); err != nil {
		return err
	}
	if hex.EncodeToString(hash.Sum(nil)) != evidence.SHA256 {
		return errors.New("original evidence file SHA256 mismatch")
	}
	return nil
}

// The metadata is never rewritten here; this helper only checks a marker's
// shape, separately from the provenance review that would justify a repair.
func typedAccountMetadata(data []byte) ([]string, bool) {
	var metadata map[string]any
	if json.Unmarshal(data, &metadata) != nil || metadata["acl_identity_kind"] != "ACCOUNT_ID" {
		return nil, false
	}
	values, ok := metadata["acl_user_ids"].([]any)
	if !ok || len(values) == 0 {
		return nil, false
	}
	seen := map[string]bool{}
	ids := make([]string, 0, len(values))
	for _, value := range values {
		id, ok := value.(string)
		if !ok || !canonicalID(id) || seen[id] {
			return nil, false
		}
		seen[id] = true
		ids = append(ids, id)
	}
	return ids, true
}
