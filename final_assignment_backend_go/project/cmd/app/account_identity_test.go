package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	authcfg "final_assignment_backend_go/project/configs/auth"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/handler"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/admin"
	authsvc "final_assignment_backend_go/project/internal/service/auth"
	"final_assignment_backend_go/project/internal/service/payment"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/gin-gonic/gin"
)

func TestRenamedAccountTokenCannotBecomeReusedUsernameAccount(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{})
	provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Algorithm: authcfg.AlgorithmHS256, Base64Secret: "identity-test-secret-at-least-32-bytes-long", AccessTokenExpiration: time.Hour})
	if err != nil {
		t.Fatal(err)
	}
	accounts := repo.NewAuthAccountRepo(db)
	svc := authsvc.NewAuthWsService(accounts, provider)
	registration := authsvc.RegisterRequest{Username: "reused-name", Password: "identity-password"}
	if _, err := svc.RegisterUser(registration); err != nil {
		t.Fatal(err)
	}
	original, err := accounts.FindByUsername(registration.Username)
	if err != nil {
		t.Fatal(err)
	}
	login, err := svc.Login(authsvc.LoginRequest{Username: registration.Username, Password: registration.Password})
	if err != nil {
		t.Fatal(err)
	}
	renamed := "renamed-original"
	if _, err := admin.NewUserManagementService(repo.NewUserManagementRepo(db)).ApplyPatch("", int(original.UserID), domain.UserProfilePatch{Username: &renamed}, "admin"); err != nil {
		t.Fatal(err)
	}
	if _, err := svc.RegisterUser(registration); err != nil {
		t.Fatal(err)
	}
	replacement, err := accounts.FindByUsername(registration.Username)
	if err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(requiredPrincipal(provider, nil, accounts))
	router.GET("/profile", func(c *gin.Context) {
		profile, err := svc.GetCurrentUserProfile(c.GetString("username"), c.GetUint64("authUserID"))
		if err != nil {
			c.AbortWithStatus(http.StatusUnauthorized)
			return
		}
		c.JSON(http.StatusOK, profile)
	})
	request := httptest.NewRequest(http.MethodGet, "/profile", nil)
	request.Header.Set("Authorization", "Bearer "+login["accessToken"].(string))
	response := httptest.NewRecorder()
	router.ServeHTTP(response, request)
	var profile struct {
		AuthUserID uint64 `json:"authUserId"`
	}
	if err := json.Unmarshal(response.Body.Bytes(), &profile); err != nil {
		t.Fatal(err)
	}
	if response.Code != http.StatusOK || profile.AuthUserID != original.UserID {
		t.Fatalf("original credential became replacement account: HTTP %d original %d replacement %d response %s", response.Code, original.UserID, replacement.UserID, response.Body.String())
	}
}

func TestRolelessAccountKeepsUserAccessAfterLogin(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{}, &domain.PaymentRecord{})
	provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Algorithm: authcfg.AlgorithmHS256, Base64Secret: "roleless-account-secret-at-least-32-bytes", AccessTokenExpiration: time.Hour})
	if err != nil {
		t.Fatal(err)
	}
	user := domain.UserManagement{Username: "legacy-no-roles", Password: "legacy-password", Status: "Active"}
	if err := db.Create(&user).Error; err != nil {
		t.Fatal(err)
	}
	id := int64(user.UserID)
	driver := domain.DriverInformation{AuthUserID: &id}
	if err := db.Create(&driver).Error; err != nil {
		t.Fatal(err)
	}
	accounts := repo.NewAuthAccountRepo(db)
	svc := authsvc.NewAuthWsService(accounts, provider)
	login, err := svc.Login(authsvc.LoginRequest{Username: user.Username, Password: user.Password})
	if err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(requiredPrincipal(provider, nil, accounts))
	handler.NewPaymentRecordController(payment.NewPaymentRecordService(repo.NewPaymentRecordRepo(db)), svc).RegisterRoutes(router.Group("/api"))
	request := httptest.NewRequest(http.MethodGet, fmt.Sprintf("/api/payments/driver/%d", driver.DriverID), nil)
	request.Header.Set("Authorization", "Bearer "+login["accessToken"].(string))
	response := httptest.NewRecorder()
	router.ServeHTTP(response, request)
	if response.Code != http.StatusOK {
		t.Fatalf("login USER lost current own access: HTTP %d %s", response.Code, response.Body.String())
	}
}

func TestAccountProfilePatchKeepsOwnerWhenRenamedDuringRequest(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{}, &domain.DriverInformation{}, &reliability.RequestHistory{})
	provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Algorithm: authcfg.AlgorithmHS256, Base64Secret: "mid-request-account-secret-at-least-32-bytes", AccessTokenExpiration: time.Hour})
	if err != nil {
		t.Fatal(err)
	}
	accounts := repo.NewAuthAccountRepo(db)
	svc := authsvc.NewAuthWsService(accounts, provider)
	registration := authsvc.RegisterRequest{Username: "request-old-name", Password: "identity-password"}
	if _, err := svc.RegisterUser(registration); err != nil {
		t.Fatal(err)
	}
	first, err := accounts.FindByUsername(registration.Username)
	if err != nil {
		t.Fatal(err)
	}
	login, err := svc.Login(authsvc.LoginRequest{Username: registration.Username, Password: registration.Password})
	if err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(requiredPrincipal(provider, nil, accounts))
	router.Use(func(c *gin.Context) {
		if err := db.Table("sys_user").Where("user_id=?", first.UserID).Update("username", "request-new-name").Error; err != nil {
			t.Fatal(err)
		}
		if _, err := svc.RegisterUser(registration); err != nil {
			t.Fatal(err)
		}
		c.Next()
	})
	handler.NewUserManagementController(admin.NewUserManagementService(repo.NewUserManagementRepo(db))).RegisterRoutes(router.Group("/api"))
	request := httptest.NewRequest(http.MethodPut, "/api/users/me", strings.NewReader(`{"email":"original@example.test"}`))
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Authorization", "Bearer "+login["accessToken"].(string))
	request.Header.Set("Idempotency-Key", "mid-request-profile")
	response := httptest.NewRecorder()
	router.ServeHTTP(response, request)
	if response.Code != http.StatusOK {
		t.Fatalf("profile patch: HTTP %d %s", response.Code, response.Body.String())
	}
	original, err := accounts.FindByID(first.UserID)
	if err != nil {
		t.Fatal(err)
	}
	replacement, err := accounts.FindByUsername(registration.Username)
	if err != nil {
		t.Fatal(err)
	}
	if original.Email != "original@example.test" || replacement.Email != "" {
		t.Fatalf("patch crossed account boundary: original=%#v replacement=%#v", original, replacement)
	}
}

func TestPrincipalRejectsLegacyAndCurrentlyInactiveAccount(t *testing.T) {
	db := mysqltest.Open(t, &domain.UserManagement{}, &domain.RoleManagement{}, &domain.SysUserRole{})
	provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{Algorithm: authcfg.AlgorithmHS256, Base64Secret: "principal-account-secret-at-least-32-bytes", AccessTokenExpiration: time.Hour})
	if err != nil {
		t.Fatal(err)
	}
	user := domain.UserManagement{Username: "principal-original", Status: "Active"}
	if err := db.Create(&user).Error; err != nil {
		t.Fatal(err)
	}
	token, err := provider.CreateToken(user.Username, "USER", uint64(user.UserID))
	if err != nil {
		t.Fatal(err)
	}
	legacy, err := provider.CreateToken(user.Username, "USER")
	if err != nil {
		t.Fatal(err)
	}
	router := gin.New()
	router.Use(requiredPrincipal(provider, nil, repo.NewAuthAccountRepo(db)))
	router.GET("/identity", func(c *gin.Context) { c.JSON(http.StatusOK, gin.H{"id": c.GetUint64("authUserID")}) })
	check := func(value string, want int) {
		t.Helper()
		request := httptest.NewRequest(http.MethodGet, "/identity", nil)
		request.Header.Set("Authorization", "Bearer "+value)
		response := httptest.NewRecorder()
		router.ServeHTTP(response, request)
		if response.Code != want {
			t.Fatalf("principal HTTP %d want %d: %s", response.Code, want, response.Body.String())
		}
	}
	check(token, http.StatusOK)
	check(legacy, http.StatusUnauthorized)
	if err := db.Model(&user).Update("status", "Disabled").Error; err != nil {
		t.Fatal(err)
	}
	check(token, http.StatusUnauthorized)
	if err := db.Delete(&user).Error; err != nil {
		t.Fatal(err)
	}
	check(token, http.StatusUnauthorized)
}
