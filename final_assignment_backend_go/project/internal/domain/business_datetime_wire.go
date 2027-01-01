package domain

import (
	"encoding/json"
	"time"
)

func marshalLocalDateTimes(value any, names ...string) ([]byte, error) {
	body, err := json.Marshal(value)
	if err != nil {
		return nil, err
	}
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(body, &fields); err != nil {
		return nil, err
	}
	for _, name := range names {
		var text string
		if err := json.Unmarshal(fields[name], &text); err != nil {
			return nil, err
		}
		if wall, err := time.Parse(time.RFC3339, text); err == nil {
			fields[name], _ = json.Marshal(localDateTime(&wall))
		}
	}
	return json.Marshal(fields)
}

func (d DeductionInformation) MarshalJSON() ([]byte, error) {
	type fields DeductionInformation
	return marshalLocalDateTimes(fields(d), "deductionTime", "approvalTime", "restoreTime")
}
func (d *DeductionInformation) UnmarshalJSON(body []byte) error {
	type fields DeductionInformation
	return unmarshalBusinessDateTime(body, (*fields)(d), "deductionTime", "approvalTime", "restoreTime")
}
func (l LoginLog) MarshalJSON() ([]byte, error) {
	type fields LoginLog
	return marshalLocalDateTimes(fields(l), "loginTime", "logoutTime")
}
func (l *LoginLog) UnmarshalJSON(body []byte) error {
	type fields LoginLog
	return unmarshalBusinessDateTime(body, (*fields)(l), "loginTime", "logoutTime")
}
func (l OperationLog) MarshalJSON() ([]byte, error) {
	type fields OperationLog
	return marshalLocalDateTimes(fields(l), "operationTime")
}
func (l *OperationLog) UnmarshalJSON(body []byte) error {
	type fields OperationLog
	return unmarshalBusinessDateTime(body, (*fields)(l), "operationTime")
}
func (l SystemLogs) MarshalJSON() ([]byte, error) {
	type fields SystemLogs
	return marshalLocalDateTimes(fields(l), "operationTime")
}
func (l *SystemLogs) UnmarshalJSON(body []byte) error {
	type fields SystemLogs
	return unmarshalBusinessDateTime(body, (*fields)(l), "operationTime")
}
func (b BackupRestore) MarshalJSON() ([]byte, error) {
	type fields BackupRestore
	return marshalLocalDateTimes(fields(b), "backupTime", "restoreTime")
}
func (b *BackupRestore) UnmarshalJSON(body []byte) error {
	type fields BackupRestore
	return unmarshalBusinessDateTime(body, (*fields)(b), "backupTime", "restoreTime")
}
func (a AppealReview) MarshalJSON() ([]byte, error) {
	type fields AppealReview
	return marshalLocalDateTimes(fields(a), "reviewTime")
}
func (a *AppealReview) UnmarshalJSON(body []byte) error {
	type fields AppealReview
	return unmarshalBusinessDateTime(body, (*fields)(a), "reviewTime")
}
