package handler

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"time"

	"github.com/gin-gonic/gin"

	"final_assignment_backend_go/project/internal/ai"
	"final_assignment_backend_go/project/internal/reliability"
	service "final_assignment_backend_go/project/internal/service/ai"
)

// AiChatHandler handles AI chat streaming requests
type AiChatHandler struct {
	chatPipeline *ai.ChatPipeline
	bulkhead     *reliability.ModelBulkhead
}

// NewAiChatHandler creates a new AiChatHandler
func NewAiChatHandler(chatPipeline *ai.ChatPipeline) *AiChatHandler {
	return &AiChatHandler{
		chatPipeline: chatPipeline,
		bulkhead:     reliability.NewModelBulkhead(2),
	}
}

// StreamChat handles POST /api/ai/chat/stream
// Returns Server-Sent Events (SSE) stream
func (h *AiChatHandler) StreamChat(c *gin.Context) {
	// Parse request body
	var req service.AiChatStreamRequest
	if err := c.ShouldBindJSON(&req); err != nil {
		c.JSON(http.StatusBadRequest, gin.H{
			"success": false,
			"error":   "Invalid request format: " + err.Error(),
		})
		return
	}

	// Validate request
	if req.Message == "" {
		c.JSON(http.StatusBadRequest, gin.H{
			"success": false,
			"error":   "Message is required",
		})
		return
	}

	// Set SSE headers
	c.Header("Content-Type", "text/event-stream")
	c.Header("Cache-Control", "no-cache")
	c.Header("Connection", "keep-alive")
	c.Header("X-Accel-Buffering", "no") // Disable nginx buffering

	if req.Metadata == nil {
		req.Metadata = map[string]any{}
	}
	// 身份只来自服务端：请求体里的 username / userId / roles / department 一律丢弃，
	// 没有有效令牌时身份为空，检索链路只能看到 PUBLIC 文档。
	usernameValue, _ := c.Get("username")
	rolesValue, _ := c.Get("normalizedRoles")
	username, _ := usernameValue.(string)
	roles, _ := rolesValue.([]string)
	req.Metadata["username"] = username
	accountID := c.GetUint64("authUserID")
	req.Metadata["accountId"] = accountID
	if accountID > 0 {
		req.Metadata["userId"] = "account:" + strconv.FormatUint(accountID, 10)
	} else {
		req.Metadata["userId"] = ""
	}
	req.Metadata["roles"] = roles
	delete(req.Metadata, "department")
	delete(req.Metadata, "driverId")
	if req.SessionKey == "" {
		req.SessionKey = fmt.Sprintf("sess-%d", time.Now().UnixNano())
	}
	if runtime := h.chatPipeline.Agent(); runtime != nil {
		userKey := fmt.Sprint(req.Metadata["userId"])
		if !runtime.Store.BindSession(userKey, req.SessionKey) {
			h.writeSSE(c.Writer, "error", map[string]any{
				"type":       "error",
				"sessionKey": req.SessionKey,
				"payload":    map[string]any{"message": "不能使用其他用户的会话"},
			})
			return
		}
	}

	if h.bulkhead != nil && !h.bulkhead.TryAcquire() {
		reliability.NoteAIFallback()
		c.Header("Content-Type", "text/event-stream")
		c.Header("Cache-Control", "no-cache")
		c.Header("Connection", "keep-alive")
		c.Status(http.StatusOK)
		h.writeSSE(c.Writer, "done", map[string]any{
			"type":       "done",
			"isFallback": true,
			"reason":     "bulkhead_full",
			"payload":    map[string]any{"message": "AI 暂时不可用，请稍后再试。"},
		})
		return
	}
	if h.bulkhead != nil {
		defer h.bulkhead.Release()
	}

	// Budget covers generation, one citation repair, and a judge call.
	ctx, cancel := context.WithTimeout(c.Request.Context(), 3*time.Minute)
	defer cancel()

	// Get event stream from chat pipeline
	eventChan, err := h.chatPipeline.Stream(ctx, req)
	if err != nil {
		reliability.NoteAIFallback()
		c.Status(http.StatusOK)
		h.writeSSE(c.Writer, "done", map[string]any{
			"isFallback": true,
			"reason":     "model_unavailable",
			"error":      err.Error(),
		})
		return
	}

	// Send initial session event
	h.writeSSE(c.Writer, "session", map[string]any{
		"sessionKey": req.SessionKey,
		"timestamp":  time.Now().Format(time.RFC3339),
	})
	c.Writer.Flush()

	// Stream events
	flusher, ok := c.Writer.(http.Flusher)
	if !ok {
		h.writeSSE(c.Writer, "error", map[string]any{
			"error": "Streaming not supported",
		})
		return
	}

	for event := range eventChan {
		// Convert event to SSE format
		payload := h.eventToMap(event)
		fmt.Fprintf(c.Writer, "event: %s\ndata: %s\n\n", event.Type, mustJSON(payload))
		flusher.Flush()

		// Stop on done or error
		if event.Type == service.ChatStreamEventTypeError {
			reliability.NoteAIFallback()
		}
		if event.Type == service.ChatStreamEventTypeDone || event.Type == service.ChatStreamEventTypeError {
			break
		}
	}
}

// writeSSE writes a Server-Sent Event to the response writer
func (h *AiChatHandler) writeSSE(w io.Writer, eventType string, data any) {
	// Marshal data to JSON
	jsonData, err := json.Marshal(data)
	if err != nil {
		jsonData = []byte(fmt.Sprintf(`{"error":"Failed to marshal data: %s"}`, err.Error()))
	}

	// Write SSE format: data: {json}\n\n
	fmt.Fprintf(w, "data: %s\n\n", jsonData)
}

// eventToMap converts AiChatStreamEvent to a map for JSON serialization
func (h *AiChatHandler) eventToMap(event service.AiChatStreamEvent) map[string]any {
	result := map[string]any{
		"type": event.Type,
	}
	if event.Type == service.ChatStreamEventTypeError {
		result["isFallback"] = true
		result["reason"] = "model_unavailable"
	}

	if event.SessionKey != "" {
		result["sessionKey"] = event.SessionKey
	}

	if event.MessageID != "" {
		result["messageId"] = event.MessageID
	}

	if event.Token != nil {
		result["token"] = *event.Token
	}

	if event.Payload != nil {
		result["payload"] = event.Payload
	}

	if !event.Timestamp.IsZero() {
		result["timestamp"] = event.Timestamp.Format(time.RFC3339)
	} else {
		result["timestamp"] = time.Now().Format(time.RFC3339)
	}

	return result
}

// RegisterAiChatRoutes registers AI chat routes with the gin router
func RegisterAiChatRoutes(router *gin.Engine, handler *AiChatHandler) {
	api := router.Group("/api")
	{
		ai := api.Group("/ai")
		{
			ai.POST("/chat/stream", handler.StreamChat)
		}
	}
}

func mustJSON(value any) string {
	raw, err := json.Marshal(value)
	if err != nil {
		return `{"type":"error","payload":{"message":"SSE serialization failed"}}`
	}
	return string(raw)
}
