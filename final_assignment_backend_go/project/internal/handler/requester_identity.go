package handler

import "github.com/gin-gonic/gin"

// Production authentication supplies an immutable signed account id. The empty
// slice preserves standalone controller adapters that have no auth middleware.
func requesterAccountIDs(c *gin.Context) []uint64 {
	if value, exists := c.Get("authUserID"); exists {
		id, _ := value.(uint64)
		return []uint64{id}
	}
	return nil
}
