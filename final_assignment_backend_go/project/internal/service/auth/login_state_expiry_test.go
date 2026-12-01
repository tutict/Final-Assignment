package auth

import (
	"testing"
	"time"
)

func TestAuthFailureStateExpiresAndUsesAccountIdentity(t *testing.T) {
	svc := NewAuthService(nil, nil)
	for i := 0; i < 5; i++ {
		svc.recordFailedLogin("Account@Example.com")
	}
	if err := svc.rejectIfLocked("account@example.COM"); err == nil {
		t.Fatal("case variation bypassed account lock")
	}
	key := loginStateKey("account@example.com")
	svc.lastFailedAt[key] = time.Now().Add(-16 * time.Minute)
	svc.lockedUntilByUser[key] = time.Now().Add(-time.Minute)
	if err := svc.rejectIfLocked("account@example.com"); err != nil {
		t.Fatalf("expired failure state retained: %v", err)
	}
	if len(svc.failedAttempts) != 0 {
		t.Fatal("expired failure state leaked")
	}
}
