package shared

import (
	"errors"
	"strings"
	"unicode/utf8"
)

// ValidateNewPassword applies only to newly supplied credentials. Login keeps
// accepting historical credentials and never trims the original password.
func ValidateNewPassword(raw string) error {
	length := utf8.RuneCountInString(raw)
	if strings.TrimSpace(raw) == "" || !utf8.ValidString(raw) || length < 8 || length > 100 || len(raw) > 72 {
		return errors.New("新密码须为8–100字符，UTF-8编码不超过72字节")
	}
	return nil
}
