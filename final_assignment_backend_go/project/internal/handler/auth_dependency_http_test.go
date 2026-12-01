package handler

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/gin-gonic/gin"
)

type authDependencyStub struct {
	AuthService
	err error
}

func (s authDependencyStub) Refresh(string) (map[string]any, error) { return nil, s.err }
func (s authDependencyStub) Logout(string, string) error            { return s.err }

func TestAuthDependencyFailureReturnsServiceUnavailable(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, path := range []string{"/api/auth/refresh", "/api/auth/logout"} {
		t.Run(path, func(t *testing.T) {
			r := gin.New()
			r.Use(func(c *gin.Context) { c.Set("username", "audit-user"); c.Next() })
			h := NewAuthHandler(authDependencyStub{err: context.DeadlineExceeded})
			r.POST("/api/auth/refresh", h.Refresh)
			r.POST("/api/auth/logout", h.Logout)
			req := httptest.NewRequest("POST", path, strings.NewReader(`{"refreshToken":"synthetic"}`))
			req.Header.Set("Content-Type", "application/json")
			res := httptest.NewRecorder()
			r.ServeHTTP(res, req)
			if res.Code != http.StatusServiceUnavailable {
				t.Fatalf("dependency failure status=%d body=%s", res.Code, res.Body.String())
			}
		})
	}
}
