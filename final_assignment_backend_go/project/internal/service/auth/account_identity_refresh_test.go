package auth

import (
	"errors"
	"fmt"
	"testing"
	"time"

	authcfg "final_assignment_backend_go/project/configs/auth"
	crypt "final_assignment_backend_go/project/internal/auth"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
)

func TestRefreshKeepsOriginalAccountAfterRenameAndUsernameReuse(t *testing.T) {
	for _, persisted := range []bool{false, true} {
		t.Run(fmt.Sprint(persisted), func(t *testing.T) {
			db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{}, &domain.RefreshToken{})
			provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Algorithm: authcfg.AlgorithmHS256, Base64Secret: "refresh-account-secret-at-least-32-bytes", AccessTokenExpiration: time.Hour})
			if err != nil {
				t.Fatal(err)
			}
			accounts := repo.NewAuthAccountRepo(db)
			svc := NewAuthWsService(accounts, provider)
			if persisted {
				crypto, err := crypt.NewPqcTokenCrypto("", "")
				if err != nil {
					t.Fatal(err)
				}
				svc.SetRefreshTokenService(NewRefreshTokenService(repo.NewRefreshTokenRepo(db), crypto, 3600))
			}
			registration := RegisterRequest{Username: "reused-refresh-name", Password: "identity-password"}
			if _, err := svc.RegisterUser(registration); err != nil {
				t.Fatal(err)
			}
			original, err := accounts.FindByUsername(registration.Username)
			if err != nil {
				t.Fatal(err)
			}
			login, err := svc.Login(LoginRequest{Username: registration.Username, Password: registration.Password})
			if err != nil {
				t.Fatal(err)
			}
			token := login["accessToken"].(string)
			if persisted {
				token = login["refreshToken"].(string)
			}
			if err := db.Table("sys_user").Where("user_id=?", original.UserID).Update("username", "original-renamed").Error; err != nil {
				t.Fatal(err)
			}
			if _, err := svc.RegisterUser(registration); err != nil {
				t.Fatal(err)
			}
			result, err := svc.Refresh(token)
			if err != nil {
				t.Fatal(err)
			}
			id, err := provider.GetAccountIDFromToken(result["jwtToken"].(string))
			if err != nil || id != original.UserID || result["username"] != "original-renamed" {
				t.Fatalf("refresh changed account: %#v uid=%d %v", result, id, err)
			}
			next := result["jwtToken"].(string)
			if persisted {
				next = result["refreshToken"].(string)
			}
			if err := db.Table("sys_user").Where("user_id=?", original.UserID).Update("status", "Disabled").Error; err != nil {
				t.Fatal(err)
			}
			if _, err := svc.Refresh(next); !errors.Is(err, ErrAccountDisabled) {
				t.Fatalf("disabled original refreshed: %v", err)
			}
			if err := db.Where("user_id=?", original.UserID).Delete(&domain.UserManagement{}).Error; err != nil {
				t.Fatal(err)
			}
			if _, err := svc.Refresh(next); err == nil {
				t.Fatal("deleted original refreshed")
			}
		})
	}
}
