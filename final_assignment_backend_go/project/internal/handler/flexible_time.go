package handler

import (
	"bytes"
	"encoding/json"
	"io"
	"reflect"
	"strings"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	"github.com/gin-gonic/gin"
)

type timeSchema struct {
	prefix string
	model  any
}

var timeSchemas = []timeSchema{
	{"/api/users", domain.UserManagement{}}, {"/api/drivers", domain.DriverInformation{}},
	{"/api/vehicles", domain.VehicleInformation{}}, {"/api/offenses", domain.OffenseInformation{}},
	{"/api/fines", domain.FineInformation{}}, {"/api/deductions", domain.DeductionInformation{}},
	{"/api/appeals", domain.AppealManagement{}}, {"/api/payments", domain.PaymentRecord{}},
	{"/api/progress", domain.ProgressItem{}}, {"/api/loginLogs", domain.LoginLog{}},
	{"/api/operationLogs", domain.OperationLog{}}, {"/api/systemLogs", domain.SystemLogs{}},
	{"/api/systemSettings", domain.SystemSettings{}}, {"/api/system/settings", domain.SystemSettings{}},
	{"/api/backups", domain.BackupRestore{}}, {"/api/roles", domain.RoleManagement{}},
	{"/api/permissions", domain.PermissionManagement{}}, {"/api/logs/operation", domain.OperationLog{}},
	{"/api/logs/login", domain.LoginLog{}}, {"/api/system/logs", domain.SystemLogs{}}, {"/api/system/backup", domain.BackupRestore{}},
}

func timeFields(model any) map[string]bool {
	fields := map[string]bool{}
	typ := reflect.TypeOf(model)
	timeType := reflect.TypeOf(time.Time{})
	for i := 0; i < typ.NumField(); i++ {
		f := typ.Field(i)
		ft := f.Type
		if ft.Kind() == reflect.Pointer {
			ft = ft.Elem()
		}
		if ft != timeType {
			continue
		}
		name := strings.Split(f.Tag.Get("json"), ",")[0]
		if name != "" && name != "-" {
			fields[name] = true
		}
	}
	return fields
}

func routeTimeFields(path string) map[string]bool {
	if strings.HasPrefix(path, "/api/appeals/reviews/") || (strings.HasPrefix(path, "/api/appeals/") && strings.HasSuffix(path, "/reviews")) {
		return timeFields(domain.AppealReview{})
	}
	for _, schema := range timeSchemas {
		if path == schema.prefix || strings.HasPrefix(path, schema.prefix+"/") {
			return timeFields(schema.model)
		}
	}
	return nil
}

// Only adapt declared root time fields; credentials and free content stay opaque.
func FlexibleLocalTimeBody() gin.HandlerFunc {
	return func(c *gin.Context) {
		fields := routeTimeFields(c.Request.URL.Path)
		if len(fields) == 0 || c.Request.Body == nil || !strings.Contains(strings.ToLower(c.GetHeader("Content-Type")), "json") {
			c.Next()
			return
		}
		body, err := io.ReadAll(c.Request.Body)
		_ = c.Request.Body.Close()
		if err != nil {
			writeBodyReadError(c, err)
			return
		}
		normalized := normalizeTimeFields(body, fields)
		c.Request.Body = io.NopCloser(bytes.NewReader(normalized))
		c.Request.ContentLength = int64(len(normalized))
		c.Next()
	}
}

func normalizeLocalTimes(body []byte) []byte {
	fields := map[string]bool{}
	for _, schema := range timeSchemas {
		for field := range timeFields(schema.model) {
			fields[field] = true
		}
	}
	return normalizeTimeFields(body, fields)
}

func normalizeTimeFields(body []byte, fields map[string]bool) []byte {
	if !json.Valid(body) {
		return body
	}
	decoder := json.NewDecoder(bytes.NewReader(body))
	token, err := decoder.Token()
	if err != nil || token != json.Delim('{') {
		return body
	}
	type replacement struct {
		start, end int
		value      []byte
	}
	var changes []replacement
	for decoder.More() {
		key, err := decoder.Token()
		if err != nil {
			return body
		}
		var raw json.RawMessage
		if err := decoder.Decode(&raw); err != nil {
			return body
		}
		name, _ := key.(string)
		if !fields[name] {
			continue
		}
		var value string
		if err := json.Unmarshal(raw, &value); err != nil {
			continue
		}
		if _, err := time.Parse("2006-01-02", value); err == nil {
			value += "T00:00:00+08:00"
		} else if _, err := time.Parse("2006-01-02T15:04:05", value); err == nil {
			value += "+08:00"
		} else {
			continue
		}
		encoded, _ := json.Marshal(value)
		end := int(decoder.InputOffset())
		changes = append(changes, replacement{end - len(raw), end, encoded})
	}
	if len(changes) == 0 {
		return body
	}
	var out []byte
	position := 0
	for _, change := range changes {
		out = append(out, body[position:change.start]...)
		out = append(out, change.value...)
		position = change.end
	}
	return append(out, body[position:]...)
}
