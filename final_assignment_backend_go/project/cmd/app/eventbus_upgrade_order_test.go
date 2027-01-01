package main

import (
	"bufio"
	"bytes"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/realtime"
	"github.com/gin-gonic/gin"
	"github.com/gorilla/websocket"
)

// Hold the server just after the client can observe HTTP 101, before Upgrade
// returns. This makes event delivery during the handshake deterministic.
type heldUpgradeResponse struct {
	http.ResponseWriter
	written chan struct{}
	release <-chan struct{}
}

func (w heldUpgradeResponse) Hijack() (net.Conn, *bufio.ReadWriter, error) {
	conn, buffered, err := w.ResponseWriter.(http.Hijacker).Hijack()
	if err != nil {
		return nil, nil, err
	}
	return heldUpgradeConn{Conn: conn, written: w.written, release: w.release}, buffered, nil
}

type heldUpgradeConn struct {
	net.Conn
	written chan struct{}
	release <-chan struct{}
}

func (c heldUpgradeConn) Write(payload []byte) (int, error) {
	n, err := c.Conn.Write(payload)
	if err == nil && bytes.HasPrefix(payload, []byte("HTTP/1.1 101 ")) {
		close(c.written)
		<-c.release
	}
	return n, err
}

func TestEventBusSubscriptionIsReadyWhenUpgradeIsReceived(t *testing.T) {
	const accountID = uint64(42)
	router := gin.New()
	router.Use(func(c *gin.Context) { c.Set("authUserID", accountID) })
	registerAccountEventBusRoute(router, nil)
	written, proceed := make(chan struct{}), make(chan struct{})
	var releaseOnce sync.Once
	release := func() { releaseOnce.Do(func() { close(proceed) }) }
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		router.ServeHTTP(heldUpgradeResponse{ResponseWriter: w, written: written, release: proceed}, r)
	}))
	defer server.Close()
	defer release()
	dialer := websocket.Dialer{HandshakeTimeout: 3 * time.Second}
	conn, response, err := dialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/eventbus/websocket", nil)
	if response != nil && response.Body != nil {
		response.Body.Close()
	}
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	select {
	case <-written:
	case <-time.After(3 * time.Second):
		t.Fatal("server did not reach the controlled upgrade boundary")
	}
	if err := realtime.Default.Publish(accountID, map[string]any{"phase": "during-upgrade"}); err != nil {
		t.Fatal(err)
	}
	release()
	conn.SetReadDeadline(time.Now().Add(time.Second))
	var event map[string]any
	if err := conn.ReadJSON(&event); err != nil || event["phase"] != "during-upgrade" {
		t.Fatalf("event sent after visible upgrade was lost: %#v %v", event, err)
	}
}

func TestRejectedEventBusUpgradeCancelsSubscription(t *testing.T) {
	const accountID = uint64(43)
	router := gin.New()
	router.Use(func(c *gin.Context) { c.Set("authUserID", accountID) })
	registerAccountEventBusRoute(router, nil)
	finished := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer close(finished)
		router.ServeHTTP(w, r)
	}))
	defer server.Close()
	conn, response, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/eventbus/websocket", http.Header{"Origin": {"https://unexpected.example"}})
	if conn != nil {
		conn.Close()
	}
	if response != nil && response.Body != nil {
		response.Body.Close()
	}
	if err == nil || response == nil || response.StatusCode != http.StatusForbidden {
		t.Fatalf("unexpected origin was accepted: %v %#v", err, response)
	}
	select {
	case <-finished:
	case <-time.After(3 * time.Second):
		t.Fatal("rejected upgrade handler did not finish")
	}
	for i := 0; i < 33; i++ {
		if err := realtime.Default.Publish(accountID, i); err != nil {
			t.Fatal("rejected upgrade left a subscribed queue:", err)
		}
	}
}
