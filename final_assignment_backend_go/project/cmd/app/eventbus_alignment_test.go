package main

import (
	"fmt"
	"time"

	"final_assignment_backend_go/project/internal/auth"
	"final_assignment_backend_go/project/internal/domain"
	"final_assignment_backend_go/project/internal/realtime"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/testutil/mysqltest"
	"github.com/gin-gonic/gin"
	"github.com/gorilla/websocket"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestAnonymousEventBusIsRejected(t *testing.T) {
	router := gin.New()
	registerEventBusRoute(router)
	server := httptest.NewServer(router)
	defer server.Close()
	conn, res, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/eventbus/websocket", nil)
	if conn != nil {
		conn.Close()
	}
	if res != nil && res.Body != nil {
		defer res.Body.Close()
	}
	if err == nil || res == nil || res.StatusCode != http.StatusUnauthorized {
		t.Fatalf("anonymous upgrade allowed: %v %#v", err, res)
	}
}

func TestConnectedEventBusKeepsAccountIdentityAndRevokesInactiveAccount(t *testing.T) {
	for _, deleted := range []bool{false, true} {
		t.Run(fmt.Sprint(deleted), func(t *testing.T) {
			db := mysqltest.Open(t, &domain.UserManagement{})
			first := domain.UserManagement{Username: "reused-name", Status: "Active"}
			if err := db.Create(&first).Error; err != nil {
				t.Fatal(err)
			}
			tickets := auth.NewWsTicketService(time.Minute)
			ticket, err := tickets.Issue(first.Username, []string{"USER"}, uint64(first.UserID))
			if err != nil {
				t.Fatal(err)
			}
			if err := db.Model(&first).Update("username", "renamed-owner").Error; err != nil {
				t.Fatal(err)
			}
			second := domain.UserManagement{Username: "reused-name", Status: "Active"}
			if err := db.Create(&second).Error; err != nil {
				t.Fatal(err)
			}
			otherTicket, err := tickets.Issue(second.Username, []string{"USER"}, uint64(second.UserID))
			if err != nil {
				t.Fatal(err)
			}
			router := gin.New()
			registerAccountEventBusRoute(router, repo.NewAuthAccountRepo(db), tickets)
			server := httptest.NewServer(router)
			defer server.Close()
			dial := func(ticket string) *websocket.Conn {
				conn, response, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/eventbus/websocket?ws_ticket="+ticket, nil)
				if response != nil && response.Body != nil {
					response.Body.Close()
				}
				if err != nil {
					t.Fatal(err)
				}
				t.Cleanup(func() { conn.Close() })
				return conn
			}
			owner, other := dial(ticket.Ticket), dial(otherTicket.Ticket)
			defer owner.Close()
			defer other.Close()
			if replay, response, err := websocket.DefaultDialer.Dial("ws"+strings.TrimPrefix(server.URL, "http")+"/eventbus/websocket?ws_ticket="+ticket.Ticket, nil); err == nil {
				replay.Close()
				t.Fatal("ticket was reusable")
			} else if response != nil && response.Body != nil {
				response.Body.Close()
			}
			if err := realtime.Default.Publish(uint64(second.UserID), map[string]any{"account": "replacement"}); err != nil {
				t.Fatal(err)
			}
			if err := realtime.Default.Publish(uint64(first.UserID), map[string]any{"account": "original"}); err != nil {
				t.Fatal(err)
			}
			for conn, expected := range map[*websocket.Conn]string{owner: "original", other: "replacement"} {
				conn.SetReadDeadline(time.Now().Add(3 * time.Second))
				var event map[string]any
				if err := conn.ReadJSON(&event); err != nil || event["account"] != expected {
					t.Fatalf("account isolation %s: %#v %v", expected, event, err)
				}
			}
			if deleted {
				err = db.Delete(&first).Error
			} else {
				err = db.Model(&first).Update("status", "Disabled").Error
			}
			if err != nil {
				t.Fatal(err)
			}
			if err := realtime.Default.Publish(uint64(first.UserID), map[string]any{"account": "revoked-private-event"}); err != nil {
				t.Fatal(err)
			}
			owner.SetReadDeadline(time.Now().Add(3 * time.Second))
			var event map[string]any
			if err := owner.ReadJSON(&event); err == nil {
				t.Fatalf("inactive connected account received private event: %#v", event)
			}
		})
	}
}
