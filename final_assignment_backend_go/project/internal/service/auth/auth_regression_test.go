package auth

import (
	"context"
	"database/sql"
	"encoding/base64"
	"errors"
	"strings"
	"testing"
	"time"

	authcfg "final_assignment_backend_go/project/configs/auth"
	crypt "final_assignment_backend_go/project/internal/auth"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/admin"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"fmt"
	"gorm.io/driver/mysql"
	"gorm.io/gorm"
	"sync"
)

type auditConnPool struct{}

func (auditConnPool) PrepareContext(context.Context, string) (*sql.Stmt, error) {
	return nil, errors.New("unexpected SQL")
}
func (auditConnPool) ExecContext(context.Context, string, ...any) (sql.Result, error) {
	return nil, errors.New("unexpected SQL")
}
func (auditConnPool) QueryContext(context.Context, string, ...any) (*sql.Rows, error) {
	return nil, errors.New("unexpected SQL")
}
func (auditConnPool) QueryRowContext(context.Context, string, ...any) *sql.Row { return nil }

type auditBasePool struct{ auditConnPool }

func (p *auditBasePool) BeginTx(context.Context, *sql.TxOptions) (gorm.ConnPool, error) {
	return &auditTx{}, nil
}

type auditTx struct {
	auditConnPool
	identity byte
}

func (*auditTx) Commit() error   { return nil }
func (*auditTx) Rollback() error { return nil }

type auditAuthState struct {
	insertPool, revokePool gorm.ConnPool
	status                 string
	failRevoke             bool
	insertCount            int
}

func auditAuthFixture(t *testing.T, status string) (*AuthWsService, *RefreshTokenService, *auditAuthState) {
	t.Helper()
	crypto, err := crypt.NewPqcTokenCrypto("", "")
	if err != nil {
		t.Fatal(err)
	}
	enc, err := crypto.Encrypt("audit-raw-refresh")
	if err != nil {
		t.Fatal(err)
	}
	state := &auditAuthState{status: status}
	db, err := gorm.Open(mysql.New(mysql.Config{Conn: &auditBasePool{}, SkipInitializeWithVersion: true}), &gorm.Config{DisableAutomaticPing: true})
	if err != nil {
		t.Fatal(err)
	}
	err = db.Callback().Query().Replace("gorm:query", func(db *gorm.DB) {
		switch dest := db.Statement.Dest.(type) {
		case *domain.RefreshToken:
			*dest = domain.RefreshToken{ID: 1, UserID: 7, Token: enc, ExpiresAt: time.Now().Add(time.Hour)}
		case *sysUserRow:
			*dest = sysUserRow{UserID: 7, Username: "audit-user", Status: state.status}
		case *[]string:
			*dest = []string{"USER"}
		default:
			t.Errorf("unexpected query destination %T", dest)
		}
		db.RowsAffected = 1
	})
	if err != nil {
		t.Fatal(err)
	}
	err = db.Callback().Create().Replace("gorm:create", func(db *gorm.DB) {
		state.insertPool = db.Statement.ConnPool
		state.insertCount++
		db.RowsAffected = 1
	})
	if err != nil {
		t.Fatal(err)
	}
	err = db.Callback().Update().Replace("gorm:update", func(db *gorm.DB) {
		state.revokePool = db.Statement.ConnPool
		if state.failRevoke {
			db.AddError(errors.New("synthetic revoke failure"))
			return
		}
		db.RowsAffected = 1
	})
	if err != nil {
		t.Fatal(err)
	}
	tokenProvider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Base64Secret: base64.StdEncoding.EncodeToString([]byte(strings.Repeat("a", 32))), Algorithm: authcfg.AlgorithmHS256, AccessTokenExpiration: time.Hour})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(tokenProvider.StopRotation)
	refresh := NewRefreshTokenService(repo.NewRefreshTokenRepo(db), crypto, 3600)
	svc := NewAuthService(admin.NewUserManagementService(repo.NewUserManagementRepo(db)), tokenProvider)
	svc.SetRefreshTokenService(refresh)
	return svc, refresh, state
}

func TestAuditRefreshRotationUsesSingleTransaction(t *testing.T) {
	_, refresh, state := auditAuthFixture(t, "Active")
	if _, err := refresh.RotateRefreshToken(7, "audit-raw-refresh"); err != nil {
		t.Fatal(err)
	}
	if state.insertPool != state.revokePool {
		t.Errorf("refresh insert escaped revocation transaction: revokePool=%p insertPool=%p", state.revokePool, state.insertPool)
	}
}

func TestAuditRefreshRejectsDisabledAccount(t *testing.T) {
	svc, _, state := auditAuthFixture(t, "Disabled")
	result, err := svc.Refresh("audit-raw-refresh")
	if err == nil || result != nil || state.insertCount != 0 {
		t.Errorf("disabled account received new credentials: err=%v accessIssued=%v refreshInserts=%d", err, result != nil, state.insertCount)
	}
}

func TestAuditLogoutPropagatesRevocationFailure(t *testing.T) {
	svc, _, state := auditAuthFixture(t, "Active")
	state.failRevoke = true
	if err := svc.Logout("audit-user", ""); err == nil {
		t.Error("logout reported success after refresh-token revocation failed")
	}
}

func TestRefreshDependencyFailureDoesNotBecomeInvalidCredential(t *testing.T) {
	svc, refresh, state := auditAuthFixture(t, "Active")
	want := errors.New("synthetic database unavailable")
	if err := refresh.repo.DB().Callback().Query().Replace("gorm:query", func(db *gorm.DB) { db.AddError(want) }); err != nil {
		t.Fatal(err)
	}
	result, err := svc.Refresh("audit-raw-refresh")
	if !errors.Is(err, want) || result != nil || state.insertCount != 0 {
		t.Fatalf("result=%v err=%v inserts=%d", result != nil, err, state.insertCount)
	}
}

func TestRefreshRoleLookupFailureDoesNotIssueCredentials(t *testing.T) {
	svc, refresh, state := auditAuthFixture(t, "Active")
	db := refresh.repo.DB()
	previous := db.Callback().Query().Get("gorm:query")
	want := errors.New("synthetic role lookup unavailable")
	if err := db.Callback().Query().Replace("gorm:query", func(db *gorm.DB) {
		if _, ok := db.Statement.Dest.(*[]string); ok {
			db.AddError(want)
			return
		}
		previous(db)
	}); err != nil {
		t.Fatal(err)
	}
	result, err := svc.Refresh("audit-raw-refresh")
	if !errors.Is(err, want) || result != nil || state.insertCount != 0 {
		t.Fatalf("role dependency swallowed: err=%v issued=%v inserts=%d", err, result != nil, state.insertCount)
	}
}

func realRefreshFixture(t *testing.T) (*RefreshTokenService, *gorm.DB, string) {
	t.Helper()
	db := mysqltest.Open(t, &domain.RefreshToken{})
	crypto, err := crypt.NewPqcTokenCrypto("", "")
	if err != nil {
		t.Fatal(err)
	}
	svc := NewRefreshTokenService(repo.NewRefreshTokenRepo(db), crypto, 3600)
	raw, err := svc.CreateRefreshToken(7)
	if err != nil {
		t.Fatal(err)
	}
	return svc, db, raw
}

func TestRefreshRotationCommitFailureLeavesNoOrphan(t *testing.T) {
	svc, db, raw := realRefreshFixture(t)
	pool, err := db.DB()
	if err != nil {
		t.Fatal(err)
	}
	var revokedConnection int64
	if err := db.Callback().Update().Before("gorm:update").Register("test:remember_revoke_connection", func(tx *gorm.DB) {
		if err := tx.Session(&gorm.Session{NewDB: true}).Raw("SELECT CONNECTION_ID()").Scan(&revokedConnection).Error; err != nil {
			tx.AddError(err)
		}
	}); err != nil {
		t.Fatal(err)
	}
	if err := db.Callback().Create().After("gorm:create").Register("test:lose_revoke_connection", func(tx *gorm.DB) {
		if revokedConnection == 0 {
			tx.AddError(errors.New("revoke connection not recorded"))
			return
		}
		_, err := pool.Exec(fmt.Sprintf("KILL CONNECTION %d", revokedConnection))
		if err != nil {
			tx.AddError(err)
		}
	}); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.RotateRefreshToken(7, raw); err == nil {
		t.Fatal("rotation unexpectedly succeeded after losing commit connection")
	}
	var count int64
	if err := db.Model(&domain.RefreshToken{}).Count(&count).Error; err != nil {
		t.Fatal(err)
	}
	if count != 1 {
		t.Fatalf("commit failure left %d token rows, want original only", count)
	}
	if user, err := svc.ValidateRefreshToken(raw); err != nil || user != 7 {
		t.Fatalf("old token not restored: user=%d err=%v", user, err)
	}
}

func TestRefreshRotationConcurrentSingleConsumer(t *testing.T) {
	svc, db, raw := realRefreshFixture(t)
	start := make(chan struct{})
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i := range errs {
		wg.Add(1)
		go func(i int) { defer wg.Done(); <-start; _, errs[i] = svc.RotateRefreshToken(7, raw) }(i)
	}
	close(start)
	wg.Wait()
	winners := 0
	for _, err := range errs {
		if err == nil {
			winners++
		}
	}
	if winners != 1 {
		t.Fatalf("winners=%d errors=%v", winners, errs)
	}
	var active int64
	if err := db.Model(&domain.RefreshToken{}).Where("revoked = ?", false).Count(&active).Error; err != nil {
		t.Fatal(err)
	}
	if active != 1 {
		t.Fatalf("active refresh tokens=%d, want 1", active)
	}
}
