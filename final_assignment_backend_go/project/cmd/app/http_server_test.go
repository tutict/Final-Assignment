package main

import (
	"bufio"
	"fmt"
	"github.com/gin-gonic/gin"
	"io"
	"net"
	"net/http"
	"strings"
	"testing"
	"time"
)

func serveTestRouter(t *testing.T, handler http.Handler, timeout time.Duration) string {
	t.Helper()
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	server := newHTTPServer(listener.Addr().String(), handler, timeout)
	t.Cleanup(func() { _ = server.Close() })
	go func() { _ = server.Serve(listener) }()
	return listener.Addr().String()
}
func TestHTTPServerBoundsSlowRequestBody(t *testing.T) {
	router := newRouter()
	router.POST("/slow", func(c *gin.Context) { c.Status(200) })
	addr := serveTestRouter(t, router, 50*time.Millisecond)
	conn, err := net.Dial("tcp", addr)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(time.Second))
	_, err = fmt.Fprintf(conn, "POST /slow HTTP/1.1\r\nHost: test\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{")
	if err != nil {
		t.Fatal(err)
	}
	resp, err := http.ReadResponse(bufio.NewReader(conn), nil)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 400 {
		t.Fatalf("slow body status=%d", resp.StatusCode)
	}
}
func TestHTTPServerPreservesStreamingPastReadTimeout(t *testing.T) {
	router := newRouter()
	router.GET("/stream", func(c *gin.Context) {
		c.Header("Content-Type", "text/event-stream")
		for i := 0; i < 5; i++ {
			_, _ = io.WriteString(c.Writer, "data: chunk\n\n")
			c.Writer.Flush()
			time.Sleep(20 * time.Millisecond)
		}
	})
	addr := serveTestRouter(t, router, 20*time.Millisecond)
	client := &http.Client{Timeout: time.Second}
	resp, err := client.Get("http://" + addr + "/stream")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	if strings.Count(string(body), "data: chunk") != 5 {
		t.Fatalf("stream truncated: %s", body)
	}
}
