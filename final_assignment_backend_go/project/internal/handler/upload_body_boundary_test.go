package handler

import (
	"bytes"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	gozerorag "final_assignment_backend_go/project/internal/gozero/rag"
	"github.com/gin-gonic/gin"
)

func TestRequestBodyLimitPreservesUploadFileBoundary(t *testing.T) {
	const maxFile = 8 * 1024 * 1024
	for _, tc := range []struct {
		name    string
		path    string
		size    int
		chunked bool
		status  int
	}{
		{"maximum_file", "/api/rag/admin/documents/upload", maxFile, false, 200},
		{"chunked_maximum_file", "/api/rag/admin/documents/upload", maxFile, true, 200},
		{"oversized_file", "/api/rag/admin/documents/upload", maxFile + 1, false, 400},
		{"chunked_oversized_file", "/api/rag/admin/documents/upload", maxFile + 1, true, 400},
		{"other_route_keeps_json_limit", "/api/auth/login", 2 * 1024 * 1024, false, 413},
	} {
		t.Run(tc.name, func(t *testing.T) {
			var body bytes.Buffer
			writer := multipart.NewWriter(&body)
			part, err := writer.CreateFormFile("file", "boundary.txt")
			if err != nil {
				t.Fatal(err)
			}
			if _, err := io.Copy(part, strings.NewReader(strings.Repeat("x", tc.size))); err != nil {
				t.Fatal(err)
			}
			if err := writer.Close(); err != nil {
				t.Fatal(err)
			}
			r := gin.New()
			r.Use(RequestBodyLimit(1024*1024, 9*1024*1024))
			r.POST(tc.path, func(c *gin.Context) {
				if err := c.Request.ParseMultipartForm(maxFile); err != nil {
					t.Error(err)
					c.Status(http.StatusBadRequest)
					return
				}
				defer c.Request.MultipartForm.RemoveAll()
				file, header, err := c.Request.FormFile("file")
				if err != nil {
					t.Error(err)
					c.Status(http.StatusBadRequest)
					return
				}
				defer file.Close()
				parsed, err := gozerorag.NewUploadParser(maxFile).Parse(file, header)
				if err != nil {
					c.Status(http.StatusBadRequest)
					return
				}
				if parsed.Size != int64(tc.size) || len(parsed.Content) != tc.size {
					t.Errorf("upload changed: size=%d content=%d", parsed.Size, len(parsed.Content))
				}
				c.Status(http.StatusOK)
			})
			req := httptest.NewRequest(http.MethodPost, tc.path, &body)
			req.Header.Set("Content-Type", writer.FormDataContentType())
			if tc.chunked {
				req.ContentLength = -1
			}
			res := httptest.NewRecorder()
			r.ServeHTTP(res, req)
			if res.Code != tc.status {
				t.Fatalf("upload returned %d, expected %d: %s", res.Code, tc.status, res.Body.String())
			}
		})
	}
}
