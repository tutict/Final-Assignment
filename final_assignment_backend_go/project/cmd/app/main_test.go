package main

import (
	"bytes"
	"final_assignment_backend_go/project/internal/auth"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	appapi "final_assignment_backend_go/project/internal/app"
	"final_assignment_backend_go/project/internal/repo"
	service "final_assignment_backend_go/project/internal/service/admin"

	"github.com/gin-gonic/gin"
	"github.com/gorilla/websocket"
)

const reactDevOrigin = "http://127.0.0.1:5173"

func TestNewRouterDoesNotWriteQueryValuesToAccessLogs(t *testing.T) {
	oldMode := gin.Mode()
	gin.SetMode(gin.TestMode)
	oldWriter := gin.DefaultWriter
	var logs bytes.Buffer
	gin.DefaultWriter = &logs
	t.Cleanup(func() {
		gin.DefaultWriter = oldWriter
		gin.SetMode(oldMode)
	})

	router := newRouter()
	router.GET("/api/ai/chat/actions", func(c *gin.Context) {
		c.Status(http.StatusOK)
	})
	request := httptest.NewRequest(
		http.MethodGet,
		"/api/ai/chat/actions?message=phone-13800138000",
		nil,
	)
	response := httptest.NewRecorder()
	router.ServeHTTP(response, request)

	if response.Code != http.StatusOK {
		t.Fatalf("status = %d, want %d", response.Code, http.StatusOK)
	}
	if strings.Contains(logs.String(), "13800138000") {
		t.Fatalf("access log contains query value: %s", logs.String())
	}
	if !strings.Contains(logs.String(), "/api/ai/chat/actions") {
		t.Fatalf("access log omitted the route: %s", logs.String())
	}
}

func TestRegisterRoutesDoesNotPanic(t *testing.T) {
	oldMode := gin.Mode()
	gin.SetMode(gin.TestMode)
	t.Cleanup(func() { gin.SetMode(oldMode) })

	router := gin.New()
	userService := service.NewUserManagementService(repo.NewUserManagementRepo(nil))

	appapi.RegisterHTTP(router, nil, userService, nil, nil)

	if len(router.Routes()) == 0 {
		t.Fatal("expected routes to be registered")
	}
}

func TestAccessPolicyRequiresAdminForAdminPaths(t *testing.T) {
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("role", "USER")
		c.Next()
	})
	router.Use(accessPolicy())
	router.GET("/api/users", func(c *gin.Context) {
		c.Status(http.StatusNoContent)
	})

	req := httptest.NewRequest(http.MethodGet, "/api/users", nil)
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)

	if res.Code != http.StatusForbidden {
		t.Fatalf("expected forbidden for non-admin user, got %d", res.Code)
	}
}

func TestAccessPolicyAllowsSuperAdminForAdminPaths(t *testing.T) {
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("role", "SUPER_ADMIN")
		c.Set("normalizedRoles", []string{"SUPER_ADMIN"})
		c.Next()
	})
	router.Use(accessPolicy())
	router.GET("/api/users", func(c *gin.Context) {
		c.Status(http.StatusNoContent)
	})

	req := httptest.NewRequest(http.MethodGet, "/api/users", nil)
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)

	if res.Code != http.StatusNoContent {
		t.Fatalf("expected SUPER_ADMIN to access governance path, got %d", res.Code)
	}
}

func TestAccessPolicyAllowsCurrentUserPath(t *testing.T) {
	router := gin.New()
	router.Use(func(c *gin.Context) {
		c.Set("role", "USER")
		c.Next()
	})
	router.Use(accessPolicy())
	router.GET("/api/users/me", func(c *gin.Context) {
		c.Status(http.StatusNoContent)
	})

	req := httptest.NewRequest(http.MethodGet, "/api/users/me", nil)
	res := httptest.NewRecorder()
	router.ServeHTTP(res, req)

	if res.Code != http.StatusNoContent {
		t.Fatalf("expected current user path to be allowed, got %d", res.Code)
	}
}

func TestCorsPreflightAllowsReactLoginOrigin(t *testing.T) {
	router := gin.New()
	router.Use(devCorsMiddleware())
	router.POST("/api/auth/login", func(c *gin.Context) {
		c.Status(http.StatusNoContent)
	})

	req := httptest.NewRequest(http.MethodOptions, "/api/auth/login", nil)
	req.Header.Set("Origin", reactDevOrigin)
	req.Header.Set("Access-Control-Request-Method", http.MethodPost)
	req.Header.Set("Access-Control-Request-Headers", "content-type, authorization")
	res := httptest.NewRecorder()

	router.ServeHTTP(res, req)

	if res.Code != http.StatusNoContent {
		t.Fatalf("expected CORS preflight to return 204, got %d", res.Code)
	}
	if got := res.Header().Get("Access-Control-Allow-Origin"); got != reactDevOrigin {
		t.Fatalf("expected React origin to be allowed, got %q", got)
	}
	if got := res.Header().Get("Access-Control-Allow-Headers"); !strings.Contains(got, "Authorization") || !strings.Contains(got, "Idempotency-Key") || !strings.Contains(got, "X-Trace-Id") {
		t.Fatalf("expected ledger headers to be allowed, got %q", got)
	}
	if got := res.Header().Get("Access-Control-Allow-Credentials"); got != "true" {
		t.Fatalf("credentials = %q", got)
	}

	denied := httptest.NewRequest(http.MethodOptions, "/api/auth/login", nil)
	denied.Header.Set("Origin", "http://evil.example")
	deniedRes := httptest.NewRecorder()
	router.ServeHTTP(deniedRes, denied)
	if got := deniedRes.Header().Get("Access-Control-Allow-Origin"); got != "" {
		t.Fatalf("unexpected origin %q", got)
	}
	flutter := httptest.NewRequest(http.MethodOptions, "/api/auth/login", nil)
	flutter.Header.Set("Origin", "http://localhost:8080")
	flutterRes := httptest.NewRecorder()
	router.ServeHTTP(flutterRes, flutter)
	if got := flutterRes.Header().Get("Access-Control-Allow-Origin"); got != "http://localhost:8080" {
		t.Fatalf("flutter origin %q", got)
	}
}

func TestEventBusWebSocketAcceptsReactOrigin(t *testing.T) {
	router := gin.New()
	router.Use(devCorsMiddleware())
	tickets := auth.NewWsTicketService(time.Second)
	ticket, err := tickets.Issue("react-user", []string{"USER"}, 1)
	if err != nil {
		t.Fatal(err)
	}
	registerEventBusRoute(router, tickets)
	server := httptest.NewServer(router)
	t.Cleanup(server.Close)

	wsURL := "ws" + strings.TrimPrefix(server.URL, "http") + "/eventbus/websocket?ws_ticket=" + ticket.Ticket
	headers := http.Header{}
	headers.Set("Origin", reactDevOrigin)
	conn, resp, err := websocket.DefaultDialer.Dial(wsURL, headers)
	if resp != nil && resp.Body != nil {
		defer resp.Body.Close()
	}
	if err != nil {
		status := 0
		if resp != nil {
			status = resp.StatusCode
		}
		t.Fatalf("expected WebSocket upgrade to succeed, status=%d err=%v", status, err)
	}
	t.Cleanup(func() { _ = conn.Close() })
}
