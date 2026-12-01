package reliability

import (
	"github.com/gin-gonic/gin"
	"net/http"
	"sync"
	"testing"
	"time"
)

func TestAuditLoginLimiterDoesNotSerializeHandlers(t *testing.T) {
	gin.SetMode(gin.TestMode)
	entered := make(chan string, 2)
	release := make(chan struct{})
	r := gin.New()
	r.POST("/api/auth/login", LoginRateLimit(), func(c *gin.Context) {
		name := loginUsername(c)
		entered <- name
		if name == "slow-user" {
			<-release
		}
		c.Status(http.StatusOK)
	})
	var wg sync.WaitGroup
	wg.Add(1)
	go func() { defer wg.Done(); postLogin(r, `{"username":"slow-user","password":"x"}`, "203.0.113.1") }()
	<-entered
	wg.Add(1)
	go func() { defer wg.Done(); postLogin(r, `{"username":"other-user","password":"x"}`, "203.0.113.2") }()
	select {
	case <-entered:
	case <-time.After(time.Second):
		t.Error("a blocked login handler held the limiter mutex and prevented another account from entering")
	}
	close(release)
	wg.Wait()
}
