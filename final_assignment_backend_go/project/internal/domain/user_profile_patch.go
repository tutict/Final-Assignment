package domain

import "time"

// UserProfilePatch is the immutable request for an account mutation.
type UserProfilePatch struct {
	Username          *string    `json:"username"`
	Password          *string    `json:"password"`
	RealName          *string    `json:"realName"`
	Email             *string    `json:"email"`
	ContactNumber     *string    `json:"contactNumber"`
	PhoneNumber       *string    `json:"phoneNumber"`
	Department        *string    `json:"department"`
	Position          *string    `json:"position"`
	Status            *string    `json:"status"`
	Remarks           *string    `json:"remarks"`
	Gender            *string    `json:"gender"`
	EmployeeNumber    *string    `json:"employeeNumber"`
	AccountExpiryDate *time.Time `json:"accountExpiryDate"`
}
