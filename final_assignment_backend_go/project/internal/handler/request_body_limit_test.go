package handler

import (
	"github.com/gin-gonic/gin"
	"io"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestRequestBodyLimitRejectsKnownAndChunkedOverflow(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, length := range []int64{17, -1} {
		r := gin.New()
		r.Use(RequestBodyLimit(16, 32))
		called := false
		r.POST("/api/auth/login", func(c *gin.Context) { called = true; c.Status(200) })
		req := httptest.NewRequest("POST", "/api/auth/login", strings.NewReader(strings.Repeat("x", 17)))
		req.ContentLength = length
		res := httptest.NewRecorder()
		r.ServeHTTP(res, req)
		if res.Code != 413 || called {
			t.Fatalf("length=%d status=%d handler=%v", length, res.Code, called)
		}
	}
}

type brokenBody struct{}

func (brokenBody) Read([]byte) (int, error) { return 0, io.ErrUnexpectedEOF }
func (brokenBody) Close() error             { return nil }
func TestUnreadableBodyDoesNotBecomeEmptySuccessfulRequest(t *testing.T) {
	gin.SetMode(gin.TestMode)
	r := gin.New()
	r.Use(RequestBodyLimit(16, 32))
	called := false
	r.POST("/api/fines", func(c *gin.Context) { called = true; c.Status(200) })
	req := httptest.NewRequest("POST", "/api/fines", nil)
	req.Body = brokenBody{}
	res := httptest.NewRecorder()
	r.ServeHTTP(res, req)
	if res.Code != 400 || called {
		t.Fatalf("read failure status=%d handler=%v", res.Code, called)
	}
}

func TestAuthAndFreeContentKeepDateStrings(t *testing.T) {
	gin.SetMode(gin.TestMode)
	for _, path := range []string{"/api/auth/login", "/api/ai/chat/stream", "/api/rag/query"} {
		r := gin.New()
		r.Use(FlexibleLocalTimeBody())
		r.POST(path, func(c *gin.Context) { body, _ := io.ReadAll(c.Request.Body); c.Data(200, "application/json", body) })
		body := `{"password":"2026-12-01","createdAt":"2026-12-01","content":{"fineDate":"2026-12-01"}}`
		req := httptest.NewRequest("POST", path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		res := httptest.NewRecorder()
		r.ServeHTTP(res, req)
		if res.Body.String() != body {
			t.Fatalf("%s changed opaque payload: %s", path, res.Body.String())
		}
	}
}
