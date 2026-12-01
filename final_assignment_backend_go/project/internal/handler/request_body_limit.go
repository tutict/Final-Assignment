package handler

import (
	"bytes"
	"errors"
	"github.com/gin-gonic/gin"
	"io"
	"net/http"
	"strings"
)

func RequestBodyLimit(maxJSON, maxUpload int64) gin.HandlerFunc {
	return func(c *gin.Context) {
		if c.Request.Body == nil {
			c.Next()
			return
		}
		upload := c.Request.URL.Path == "/api/rag/admin/documents/upload" && strings.HasPrefix(strings.ToLower(c.GetHeader("Content-Type")), "multipart/")
		limit := maxJSON
		if upload {
			limit = maxUpload
		}
		if c.Request.ContentLength > limit {
			c.AbortWithStatusJSON(http.StatusRequestEntityTooLarge, gin.H{"errorCode": "REQUEST_TOO_LARGE"})
			return
		}
		// The upload handler already owns streaming MaxBytesReader and file limits.
		if upload {
			c.Next()
			return
		}
		reader := http.MaxBytesReader(c.Writer, c.Request.Body, limit)
		body, err := io.ReadAll(reader)
		_ = reader.Close()
		if err != nil {
			writeBodyReadError(c, err)
			return
		}
		c.Request.Body = io.NopCloser(bytes.NewReader(body))
		c.Request.ContentLength = int64(len(body))
		c.Next()
	}
}

func writeBodyReadError(c *gin.Context, err error) {
	var tooLarge *http.MaxBytesError
	if errors.As(err, &tooLarge) {
		c.AbortWithStatusJSON(http.StatusRequestEntityTooLarge, gin.H{"errorCode": "REQUEST_TOO_LARGE"})
		return
	}
	c.AbortWithStatusJSON(http.StatusBadRequest, gin.H{"errorCode": "INVALID_REQUEST", "error": "request body could not be read"})
}
