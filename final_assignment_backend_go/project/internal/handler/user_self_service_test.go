package handler

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"final_assignment_backend_go/project/internal/domain"

	"github.com/gin-gonic/gin"
)

type recordingUsers struct {
	user  domain.UserManagement
	saved *domain.UserManagement
}

func TestSpringExactUsernameRouteIsAvailableToFlutter(t *testing.T) {
	users := &recordingUsers{user: domain.UserManagement{UserID: 7, Username: "driver"}}
	router := gin.New()
	NewUserManagementController(users).RegisterRoutes(router.Group("/api"))
	res := httptest.NewRecorder()
	router.ServeHTTP(res, httptest.NewRequest("GET", "/api/users/search/username/driver", nil))
	if res.Code != 200 || !strings.Contains(res.Body.String(), `"userId":7`) {
		t.Fatalf("Flutter username route status=%d body=%s", res.Code, res.Body.String())
	}
}

func (r *recordingUsers) ApplyPatch(_ string, id int, patch domain.UserProfilePatch, scope string) (*domain.UserManagement, error) {
	copy := r.user
	copy.UserID = id
	applyUserPatch(&copy, patch, scope == "admin")
	if scope == "password" && patch.Password != nil {
		copy.Password = *patch.Password
	}
	r.saved = &copy
	return &copy, nil
}
func (r *recordingUsers) SearchUsers(string, string, string, int, int) ([]domain.UserManagement, error) {
	return []domain.UserManagement{}, nil
}

func (r *recordingUsers) CheckAndInsertIdempotency(_ string, user *domain.UserManagement, _ string) error {
	copy := *user
	r.saved = &copy
	return nil
}
func (r *recordingUsers) DeleteUserByID(string) error       { return nil }
func (r *recordingUsers) DeleteUserByUsername(string) error { return nil }
func (r *recordingUsers) GetAllUsers() ([]domain.UserManagement, error) {
	return nil, nil
}
func (r *recordingUsers) GetPhoneNumbersByPrefixGlobally(string) ([]string, error) { return nil, nil }
func (r *recordingUsers) GetStatusesByPrefixGlobally(string) ([]string, error)     { return nil, nil }
func (r *recordingUsers) GetUserByID(string) (*domain.UserManagement, error) {
	copy := r.user
	return &copy, nil
}
func (r *recordingUsers) GetUserById(int) (*domain.UserManagement, error) {
	copy := r.user
	return &copy, nil
}
func (r *recordingUsers) GetUserByUsername(string) (*domain.UserManagement, error) {
	copy := r.user
	return &copy, nil
}
func (r *recordingUsers) GetUsernamesByPrefixGlobally(string) ([]string, error) { return nil, nil }
func (r *recordingUsers) GetUsersByRole(string) ([]domain.UserManagement, error) {
	return nil, nil
}
func (r *recordingUsers) GetUsersByStatus(string) ([]domain.UserManagement, error) {
	return nil, nil
}
func (r *recordingUsers) IsUsernameExists(string) bool            { return false }
func (r *recordingUsers) UpdateUser(*domain.UserManagement) error { return nil }
func (r *recordingUsers) UpdateUserByID(_ string, user *domain.UserManagement, _ string) error {
	copy := *user
	r.saved = &copy
	return nil
}

func TestNewPasswordHTTPContract(t *testing.T) {
	for _, tc := range []struct {
		name, method, path, body string
		status                   int
		password                 string
	}{
		{"create", "POST", "/api/users", `{"username":"new-user","password":"  new-password  "}`, 201, "  new-password  "},
		{"short unicode", "PUT", "/api/users/me/password", "密码密码密码密", 400, ""},
		{"blank password", "PUT", "/api/users/me/password", "        ", 400, ""},
		{"bcrypt byte limit", "PUT", "/api/users/me/password", strings.Repeat("密", 25), 400, ""},
		{"raw spaces", "PUT", "/api/users/me/password", "  new-password  ", 204, "  new-password  "},
		{"raw quotes", "PUT", "/api/users/me/password", `"abcdefgh"`, 204, `"abcdefgh"`},
		{"hash prefix is raw", "PUT", "/api/users/me/password", "$2new-password", 204, "$2new-password"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			users := &recordingUsers{user: domain.UserManagement{UserID: 7, Username: "driver", Password: "$2hashed"}}
			router := gin.New()
			router.Use(func(c *gin.Context) { c.Set("username", "driver"); c.Next() })
			NewUserManagementController(users).RegisterRoutes(router.Group("/api"))
			req := httptest.NewRequest(tc.method, tc.path, strings.NewReader(tc.body))
			req.Header.Set("Content-Type", "text/plain")
			if tc.method == "POST" {
				req.Header.Set("Content-Type", "application/json")
			}
			res := httptest.NewRecorder()
			router.ServeHTTP(res, req)
			if res.Code != tc.status {
				t.Fatalf("status=%d want=%d body=%s", res.Code, tc.status, res.Body.String())
			}
			if tc.password != "" && (users.saved == nil || users.saved.Password != tc.password) {
				t.Fatalf("raw password lost: %#v", users.saved)
			}
		})
	}
}

func TestUpdateCurrentUserKeepsPasswordAndAcceptsPhoneAlias(t *testing.T) {
	gin.SetMode(gin.TestMode)
	users := &recordingUsers{user: domain.UserManagement{
		UserID:        7,
		Username:      "driver",
		Password:      "$2hashed",
		RealName:      "旧名字",
		ContactNumber: "13800000000",
		Email:         "old@example.com",
		Status:        "Active",
	}}
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("username", "driver")
		c.Next()
	})
	ctrl := NewUserManagementController(users)
	api := router.Group("/api")
	ctrl.RegisterRoutes(api)

	req := httptest.NewRequest(http.MethodPut, "/api/users/me", strings.NewReader(`{"realName":"新名字","phoneNumber":"138****0000","email":"new@example.com","password":"should-not-apply","status":"Disabled"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Idempotency-Key", "profile-1")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	if users.saved == nil {
		t.Fatal("profile was not saved")
	}
	if users.saved.Password != "$2hashed" || users.saved.Status != "Active" || users.saved.Username != "driver" {
		t.Fatalf("self-service overwrote protected fields: %#v", users.saved)
	}
	if users.saved.RealName != "新名字" || users.saved.Email != "new@example.com" {
		t.Fatalf("profile fields not merged: %#v", users.saved)
	}
	if users.saved.ContactNumber != "13800000000" {
		t.Fatalf("masked phone was stored: %s", users.saved.ContactNumber)
	}
}

func TestUpdatePasswordAcceptsPlainText(t *testing.T) {
	gin.SetMode(gin.TestMode)
	users := &recordingUsers{user: domain.UserManagement{UserID: 7, Username: "driver", Password: "$2hashed"}}
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("username", "driver")
		c.Next()
	})
	ctrl := NewUserManagementController(users)
	api := router.Group("/api")
	ctrl.RegisterRoutes(api)

	req := httptest.NewRequest(http.MethodPut, "/api/users/me/password", strings.NewReader("new-password"))
	req.Header.Set("Content-Type", "text/plain; charset=utf-8")
	req.Header.Set("Idempotency-Key", "pwd-1")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != http.StatusNoContent {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	if users.saved == nil || users.saved.Password != "new-password" || users.saved.Username != "driver" {
		t.Fatalf("password update did not keep the account: %#v", users.saved)
	}
}

func TestUpdateUserMergesPartialPayload(t *testing.T) {
	gin.SetMode(gin.TestMode)
	users := &recordingUsers{user: domain.UserManagement{
		UserID:   9,
		Username: "admin",
		Password: "$2hashed",
		Email:    "admin@example.com",
		Status:   "Active",
	}}
	router := gin.New()
	ctrl := NewUserManagementController(users)
	api := router.Group("/api")
	ctrl.RegisterRoutes(api)

	req := httptest.NewRequest(http.MethodPut, "/api/users/9", strings.NewReader(`{"email":"next@example.com","phoneNumber":"13900001111"}`))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Idempotency-Key", "user-9")
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)
	if res.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", res.Code, res.Body.String())
	}
	if users.saved.Password != "$2hashed" || users.saved.Username != "admin" || users.saved.Email != "next@example.com" || users.saved.ContactNumber != "13900001111" {
		t.Fatalf("partial update mismatch: %#v", users.saved)
	}
}

// Recording fake behavior only; production mutations are owned by admin.ApplyPatch.
func applyUserPatch(existing *domain.UserManagement, patch userProfilePatch, admin bool) {
	if admin {
		setIfText(&existing.Username, patch.Username)
		setIfText(&existing.Department, patch.Department)
		setIfText(&existing.Position, patch.Position)
		setIfText(&existing.Status, patch.Status)
		if patch.Password != nil && *patch.Password != "" {
			existing.Password = *patch.Password
			existing.NewPassword = patch.Password
		}
	}
	setIfText(&existing.RealName, patch.RealName)
	setIfText(&existing.Email, patch.Email)
	phone := patch.ContactNumber
	if !hasText(phone) {
		phone = patch.PhoneNumber
	}
	if hasText(phone) && !strings.Contains(*phone, "*") {
		setIfText(&existing.ContactNumber, phone)
	}
	if patch.Remarks != nil && strings.TrimSpace(*patch.Remarks) != "" {
		existing.Remarks = strings.TrimSpace(*patch.Remarks)
	}
}

func setIfText(dest *string, src *string) {
	if !hasText(src) {
		return
	}
	*dest = strings.TrimSpace(*src)
}

func hasText(src *string) bool {
	return src != nil && strings.TrimSpace(*src) != ""
}
