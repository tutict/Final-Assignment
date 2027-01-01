package domain

import (
	"encoding/json"
	"time"
)

func calendarDate(value *time.Time) *string {
	if value == nil {
		return nil
	}
	date := value.Format("2006-01-02")
	return &date
}

func (d DriverInformation) MarshalJSON() ([]byte, error) {
	type fields DriverInformation
	return json.Marshal(struct {
		fields
		Birthdate        *string `json:"birthdate"`
		FirstLicenseDate *string `json:"firstLicenseDate"`
		IssueDate        *string `json:"issueDate"`
		ExpiryDate       *string `json:"expiryDate"`
	}{fields(d), calendarDate(d.Birthdate), calendarDate(d.FirstLicenseDate), calendarDate(d.IssueDate), calendarDate(d.ExpiryDate)})
}

func (v VehicleInformation) MarshalJSON() ([]byte, error) {
	type fields VehicleInformation
	return json.Marshal(struct {
		fields
		FirstRegistrationDate *string `json:"firstRegistrationDate"`
		RegistrationDate      *string `json:"registrationDate"`
		InspectionExpiryDate  *string `json:"inspectionExpiryDate"`
		InsuranceExpiryDate   *string `json:"insuranceExpiryDate"`
	}{fields(v), calendarDate(v.FirstRegistrationDate), calendarDate(v.RegistrationDate), calendarDate(v.InspectionExpiryDate), calendarDate(v.InsuranceExpiryDate)})
}

func (u UserManagement) MarshalJSON() ([]byte, error) {
	type fields UserManagement
	return json.Marshal(struct {
		fields
		AccountExpiryDate *string `json:"accountExpiryDate"`
		LastLoginTime     *string `json:"lastLoginTime"`
	}{fields(u), calendarDate(u.AccountExpiryDate), localDateTime(u.LastLoginTime)})
}

func (f FineInformation) MarshalJSON() ([]byte, error) {
	type fields FineInformation
	return json.Marshal(struct {
		fields
		FineDate        *string `json:"fineDate"`
		PaymentDeadline *string `json:"paymentDeadline"`
	}{fields(f), calendarDate(f.FineDate), calendarDate(f.PaymentDeadline)})
}
