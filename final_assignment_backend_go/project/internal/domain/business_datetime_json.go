package domain

import (
	"encoding/json"
	"time"
)

// Keep existing RFC3339 Go clients compatible while accepting Spring's
// timezone-free LocalDateTime representation at the protocol boundary.
func unmarshalBusinessDateTime(data []byte, target any, names ...string) error {
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(data, &fields); err != nil {
		return err
	}
	for _, name := range names {
		raw, ok := fields[name]
		if !ok {
			continue
		}
		var value string
		if err := json.Unmarshal(raw, &value); err != nil {
			return err
		}
		if _, err := time.Parse("2006-01-02T15:04:05", value); err == nil {
			fields[name], _ = json.Marshal(value + "Z")
		} else if parsed, err := time.Parse(time.RFC3339, value); err == nil {
			fields[name], _ = json.Marshal(AsLocalDateTime(parsed))
		}
	}
	normalized, err := json.Marshal(fields)
	if err != nil {
		return err
	}
	return json.Unmarshal(normalized, target)
}

func (o *OffenseInformation) UnmarshalJSON(data []byte) error {
	type fields OffenseInformation
	return unmarshalBusinessDateTime(data, (*fields)(o), "offenseTime", "notificationTime", "processTime")
}
func (a *AppealManagement) UnmarshalJSON(data []byte) error {
	type fields AppealManagement
	return unmarshalBusinessDateTime(data, (*fields)(a), "appealTime", "acceptanceTime", "processTime")
}
func (p *PaymentRecord) UnmarshalJSON(data []byte) error {
	type fields PaymentRecord
	return unmarshalBusinessDateTime(data, (*fields)(p), "paymentTime", "refundTime")
}

func (o OffenseInformation) MarshalJSON() ([]byte, error) {
	type fields OffenseInformation
	return json.Marshal(struct {
		fields
		OffenseTime      *string `json:"offenseTime"`
		NotificationTime *string `json:"notificationTime"`
		ProcessTime      *string `json:"processTime"`
	}{fields(o), localDateTime(&o.OffenseTime), localDateTime(o.NotificationTime), localDateTime(o.ProcessTime)})
}
func (a AppealManagement) MarshalJSON() ([]byte, error) {
	type fields AppealManagement
	return json.Marshal(struct {
		fields
		AppealTime     *string `json:"appealTime"`
		AcceptanceTime *string `json:"acceptanceTime"`
		ProcessTime    *string `json:"processTime"`
	}{fields(a), localDateTime(&a.AppealTime), localDateTime(a.AcceptanceTime), localDateTime(a.ProcessTime)})
}
func (p PaymentRecord) MarshalJSON() ([]byte, error) {
	type fields PaymentRecord
	return json.Marshal(struct {
		fields
		PaymentTime *string `json:"paymentTime"`
		RefundTime  *string `json:"refundTime"`
	}{fields(p), localDateTime(p.PaymentTime), localDateTime(p.RefundTime)})
}
