package ai

import (
	"context"
	ragsvc "final_assignment_backend_go/project/internal/service/rag"
	"strings"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/ai/agent"
	"final_assignment_backend_go/project/internal/ai/guardrail"
	aisvc "final_assignment_backend_go/project/internal/service/ai"
)

func TestNewChatPipeline(t *testing.T) {
	mockRag := &MockRagQueryService{}
	mockProvider := &MockAiProvider{}
	config := aisvc.DefaultAiChatConfig()

	pipeline, err := NewChatPipeline(mockRag, mockProvider, config)
	if err != nil {
		t.Fatalf("NewChatPipeline() error = %v", err)
	}

	if pipeline == nil {
		t.Fatal("NewChatPipeline() returned nil")
	}

	if pipeline.promptAssembler == nil {
		t.Error("ChatPipeline.promptAssembler is nil")
	}
}

func TestChatPipelineRagUsesAccountProvenance(t *testing.T) {
	pipeline := &ChatPipeline{}
	_, access := pipeline.buildRagRequest("private", map[string]any{"username": "account:1", "userId": "account:2", "accountId": uint64(1), "roles": []string{"USER"}})
	if access.UserID != "1" || access.IdentityKind != "ACCOUNT_ID" {
		t.Fatalf("RAG used ambiguous/client identity: %#v", access)
	}
	_, anonymous := pipeline.buildRagRequest("private", map[string]any{"username": "account:1", "userId": "account:2", "accountId": uint64(0)})
	if anonymous.UserID != "" || anonymous.IdentityKind != "ACCOUNT_ID" {
		t.Fatalf("anonymous inherited username ACL: %#v", anonymous)
	}
}

func TestChatPipeline_Stream(t *testing.T) {
	tests := []struct {
		name            string
		request         aisvc.AiChatStreamRequest
		mockRagResponse *ragsvc.RagQueryResponse
		mockTokens      []string
		wantMinEvents   int
		wantEventTypes  []string
	}{
		{
			name: "basic stream without RAG",
			request: aisvc.AiChatStreamRequest{
				Message:    "Hello",
				SessionKey: "test-session",
				Metadata: map[string]any{
					"ragEnabled": false,
				},
			},
			mockTokens:     []string{"Hi", " there"},
			wantMinEvents:  3, // 2 tokens + 1 done
			wantEventTypes: []string{"token", "token", "done"},
		},
		{
			name: "stream with RAG context",
			request: aisvc.AiChatStreamRequest{
				Message:    "交通违章如何处理？",
				SessionKey: "test-session",
				Metadata: map[string]any{
					"ragEnabled": true,
					"topK":       5,
					"userId":     "user123",
					"roles":      []string{"DRIVER"},
				},
			},
			mockRagResponse: &ragsvc.RagQueryResponse{
				Results: []ragsvc.RagRetrievalResult{
					{
						Title:      "违章处理流程",
						Content:    "违章处理包括查询、确认、缴纳",
						FinalScore: 0.95,
					},
				},
			},
			mockTokens:     []string{"根据", "检索", "结果"},
			wantMinEvents:  4,
			wantEventTypes: []string{"token", "token", "token", "done"},
		},
		{
			name: "stream with conversation window",
			request: aisvc.AiChatStreamRequest{
				Message:    "继续说",
				SessionKey: "test-session",
				Metadata: map[string]any{
					"ragEnabled": false,
					"conversationWindow": []map[string]any{
						{"role": "user", "content": "你好"},
						{"role": "assistant", "content": "你好，有什么可以帮你？"},
					},
				},
			},
			mockTokens:     []string{"好的"},
			wantMinEvents:  2,
			wantEventTypes: []string{"token", "done"},
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			// Setup mock RAG service
			mockRag := &MockRagQueryService{}
			if tt.mockRagResponse != nil {
				mockRag.QueryFunc = func(ctx context.Context, req ragsvc.RagQueryRequest, access ragsvc.RagAccessContext) (ragsvc.RagQueryResponse, error) {
					return *tt.mockRagResponse, nil
				}
			}

			// Setup mock AI provider
			mockProvider := &MockAiProvider{
				StreamFunc: func(ctx context.Context, prompt string, metadata map[string]any, config aisvc.AiChatConfig) (<-chan aisvc.AiToken, <-chan error) {
					tokenChan := make(chan aisvc.AiToken, len(tt.mockTokens))
					errChan := make(chan error, 1)

					go func() {
						defer close(tokenChan)
						defer close(errChan)

						for i, text := range tt.mockTokens {
							tokenChan <- aisvc.AiToken{
								Text:     text,
								Finished: i == len(tt.mockTokens)-1,
							}
						}
					}()

					return tokenChan, errChan
				},
			}

			config := aisvc.DefaultAiChatConfig()
			pipeline, err := NewChatPipeline(mockRag, mockProvider, config)
			if err != nil {
				t.Fatalf("NewChatPipeline() error = %v", err)
			}

			// Stream events
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()

			eventChan, err := pipeline.Stream(ctx, tt.request)
			if err != nil {
				t.Fatalf("ChatPipeline.Stream() error = %v", err)
			}

			// Collect events
			var events []aisvc.AiChatStreamEvent
			for event := range eventChan {
				events = append(events, event)
			}

			// Verify minimum event count
			if len(events) < tt.wantMinEvents {
				t.Errorf("ChatPipeline.Stream() event count = %d, want at least %d", len(events), tt.wantMinEvents)
			}

			// Verify event types
			if len(tt.wantEventTypes) > 0 {
				for i, wantType := range tt.wantEventTypes {
					if i >= len(events) {
						t.Errorf("ChatPipeline.Stream() missing event at index %d, want type %s", i, wantType)
						break
					}
					if events[i].Type != wantType {
						t.Errorf("ChatPipeline.Stream() event[%d].Type = %s, want %s", i, events[i].Type, wantType)
					}
				}
			}

			// Verify last event is "done"
			if len(events) > 0 {
				lastEvent := events[len(events)-1]
				if lastEvent.Type != aisvc.ChatStreamEventTypeDone {
					t.Errorf("ChatPipeline.Stream() last event type = %s, want %s", lastEvent.Type, aisvc.ChatStreamEventTypeDone)
				}
			}
		})
	}
}

func TestChatPipelineAgentAnswerWithEmptyRagSourcesIsNotRefused(t *testing.T) {
	const expected = "工具结果已整理。"
	mockRag := &MockRagQueryService{
		QueryFunc: func(context.Context, ragsvc.RagQueryRequest, ragsvc.RagAccessContext) (ragsvc.RagQueryResponse, error) {
			return ragsvc.RagQueryResponse{}, nil
		},
	}
	mockProvider := &MockAiProvider{
		StreamFunc: func(context.Context, string, map[string]any, aisvc.AiChatConfig) (<-chan aisvc.AiToken, <-chan error) {
			tokens := make(chan aisvc.AiToken, 1)
			errors := make(chan error)
			tokens <- aisvc.AiToken{Text: expected, Finished: true}
			close(tokens)
			close(errors)
			return tokens, errors
		},
	}
	pipeline, err := NewChatPipeline(mockRag, mockProvider, aisvc.DefaultAiChatConfig())
	if err != nil {
		t.Fatalf("NewChatPipeline() error = %v", err)
	}
	pipeline.SetAgent(agent.NewRuntime(nil))
	pipeline.SetGuardrail(&guardrail.Stage{
		Policy: guardrail.CitationPolicy{EnforcementEnabled: true},
	})

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	events, err := pipeline.Stream(ctx, aisvc.AiChatStreamRequest{
		Message:    "备份恢复系统",
		SessionKey: "agent-empty-rag",
		Metadata: map[string]any{
			"ragEnabled": true,
			"roles":      []string{"SUPER_ADMIN"},
		},
	})
	if err != nil {
		t.Fatalf("Stream() error = %v", err)
	}

	var answer strings.Builder
	var sawAgentAction bool
	for event := range events {
		if event.Type == "action" {
			sawAgentAction = true
		}
		if event.Type == aisvc.ChatStreamEventTypeToken && event.Token != nil {
			answer.WriteString(*event.Token)
		}
	}
	if !sawAgentAction {
		t.Fatal("expected the agent tool action to be preserved")
	}
	if got := answer.String(); got != expected {
		t.Fatalf("agent answer = %q, want %q", got, expected)
	}
}

func TestChatPipelineStillRefusesUnbackedModelFallbackAfterAgentNoOp(t *testing.T) {
	mockRag := &MockRagQueryService{
		QueryFunc: func(context.Context, ragsvc.RagQueryRequest, ragsvc.RagAccessContext) (ragsvc.RagQueryResponse, error) {
			return ragsvc.RagQueryResponse{}, nil
		},
	}
	mockProvider := &MockAiProvider{
		StreamFunc: func(context.Context, string, map[string]any, aisvc.AiChatConfig) (<-chan aisvc.AiToken, <-chan error) {
			tokens := make(chan aisvc.AiToken, 1)
			errors := make(chan error)
			tokens <- aisvc.AiToken{Text: "无引用的模型回答。", Finished: true}
			close(tokens)
			close(errors)
			return tokens, errors
		},
	}
	pipeline, err := NewChatPipeline(mockRag, mockProvider, aisvc.DefaultAiChatConfig())
	if err != nil {
		t.Fatalf("NewChatPipeline() error = %v", err)
	}
	pipeline.SetAgent(agent.NewRuntime(nil))
	pipeline.SetGuardrail(&guardrail.Stage{
		Policy: guardrail.CitationPolicy{EnforcementEnabled: true},
	})

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	events, err := pipeline.Stream(ctx, aisvc.AiChatStreamRequest{
		Message:    "你好",
		SessionKey: "agent-noop-fallback",
		Metadata:   map[string]any{"ragEnabled": true},
	})
	if err != nil {
		t.Fatalf("Stream() error = %v", err)
	}
	var answer strings.Builder
	for event := range events {
		if event.Type == aisvc.ChatStreamEventTypeToken && event.Token != nil {
			answer.WriteString(*event.Token)
		}
	}
	if got := answer.String(); got != guardrail.NoSourceAnswer {
		t.Fatalf("model fallback answer = %q, want no-source refusal %q", got, guardrail.NoSourceAnswer)
	}
}

func TestChatPipeline_ExtractRoles(t *testing.T) {
	tests := []struct {
		name     string
		metadata map[string]any
		want     []string
	}{
		{
			name:     "no roles in metadata",
			metadata: map[string]any{},
			want:     []string{"DRIVER"},
		},
		{
			name: "roles as string slice",
			metadata: map[string]any{
				"roles": []string{"ADMIN", "DRIVER"},
			},
			want: []string{"ADMIN", "DRIVER"},
		},
		{
			name: "roles as any slice",
			metadata: map[string]any{
				"roles": []any{"SUPER_ADMIN"},
			},
			want: []string{"SUPER_ADMIN"},
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := extractRoles(tt.metadata)
			if len(got) != len(tt.want) {
				t.Errorf("extractRoles() = %v, want %v", got, tt.want)
				return
			}
			for i := range got {
				if got[i] != tt.want[i] {
					t.Errorf("extractRoles()[%d] = %s, want %s", i, got[i], tt.want[i])
				}
			}
		})
	}
}

func TestChatPipeline_BuildRagRequestHonoursRequestedTopK(t *testing.T) {
	pipeline, err := NewChatPipeline(&MockRagQueryService{}, &MockAiProvider{}, aisvc.DefaultAiChatConfig())
	if err != nil {
		t.Fatalf("NewChatPipeline() error = %v", err)
	}

	tests := []struct {
		name     string
		metadata map[string]any
		want     int
	}{
		{
			name:     "json numbers arrive as float64",
			metadata: map[string]any{"ragTopK": float64(5)},
			want:     5,
		},
		{
			name:     "topK as float64",
			metadata: map[string]any{"topK": float64(3)},
			want:     3,
		},
		{
			name:     "ragTopK wins over topK",
			metadata: map[string]any{"ragTopK": float64(5), "topK": float64(9)},
			want:     5,
		},
		{
			name:     "int metadata is accepted",
			metadata: map[string]any{"ragTopK": 7},
			want:     7,
		},
		{
			name:     "non positive values fall back to the default",
			metadata: map[string]any{"ragTopK": float64(0)},
			want:     10,
		},
		{
			name:     "missing metadata falls back to the default",
			metadata: map[string]any{},
			want:     10,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			request, _ := pipeline.buildRagRequest("问题", tt.metadata)
			if request.TopK == nil {
				t.Fatal("topK is nil")
			}
			if *request.TopK != tt.want {
				t.Fatalf("topK = %d, want %d", *request.TopK, tt.want)
			}
		})
	}
}

func TestChatPipeline_ExtractConversationWindow(t *testing.T) {
	tests := []struct {
		name         string
		metadata     map[string]any
		wantLen      int
		wantContains string
	}{
		{
			name:     "no conversation window",
			metadata: map[string]any{},
			wantLen:  0,
		},
		{
			name: "structured conversation window",
			metadata: map[string]any{
				"conversationWindow": []any{
					map[string]any{"role": "user", "content": "你好"},
					map[string]any{"role": "assistant", "content": "你好，有什么可以帮你？"},
				},
			},
			wantLen:      2,
			wantContains: "user: 你好",
		},
		{
			name: "string array conversation window",
			metadata: map[string]any{
				"conversationWindow": []string{
					"user: Hello",
					"assistant: Hi there",
				},
			},
			wantLen:      2,
			wantContains: "user: Hello",
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			got := extractConversationWindow(tt.metadata)
			if len(got) != tt.wantLen {
				t.Errorf("extractConversationWindow() length = %d, want %d", len(got), tt.wantLen)
			}
			if tt.wantContains != "" {
				found := false
				for _, msg := range got {
					if msg == tt.wantContains {
						found = true
						break
					}
				}
				if !found {
					t.Errorf("extractConversationWindow() does not contain %q, got %v", tt.wantContains, got)
				}
			}
		})
	}
}
