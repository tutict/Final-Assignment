package rag

import (
	"context"
	"encoding/json"
	"os"
	"testing"
	"time"

	"final_assignment_backend_go/project/internal/domain"
	elasticsearch "github.com/elastic/go-elasticsearch/v8"
	"github.com/google/uuid"
)

func TestLiveElasticsearchRejectsOlderProcessingGeneration(t *testing.T) {
	url := os.Getenv("GO_TEST_ES_URL")
	if url == "" {
		t.Skip("set GO_TEST_ES_URL to an isolated Elasticsearch server")
	}
	client, err := elasticsearch.NewClient(elasticsearch.Config{Addresses: []string{url}, DisableRetry: true})
	if err != nil {
		t.Fatal(err)
	}
	name := "go-hardening-fence-" + uuid.NewString()
	manager := NewElasticsearchIndexManager(client, ElasticsearchIndexConfig{IndexName: name, AliasName: name + "-alias", Dimensions: 2, TextAnalyzer: "standard"})
	t.Cleanup(func() {
		resp, err := client.Indices.Delete([]string{name})
		if err != nil {
			t.Errorf("cleanup index: %v", err)
		} else {
			_ = resp.Body.Close()
		}
	})
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	doc := domain.RagDocument{ID: "doc", Title: "synthetic", ACLScope: "PUBLIC"}
	chunk := domain.RagChunk{ID: "chunk", DocumentID: "doc", Content: "new result", ProcessingGeneration: 2}
	if err := manager.IndexChunk(ctx, doc, chunk, []float32{0.5, 0.5}, "test", "test"); err != nil {
		t.Fatal(err)
	}
	chunk.Content = "old result"
	chunk.ProcessingGeneration = 1
	if err := manager.IndexChunk(ctx, doc, chunk, []float32{0.2, 0.8}, "test", "test"); err == nil {
		t.Fatal("old generation overwrote newer vector")
	}
	resp, err := client.Get(name+"-alias", "chunk")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	var saved struct {
		Version int64          `json:"_version"`
		Source  map[string]any `json:"_source"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&saved); err != nil {
		t.Fatal(err)
	}
	if saved.Version != 2 || saved.Source["content"] != "new result" {
		t.Fatalf("stored version=%d content=%v", saved.Version, saved.Source["content"])
	}
}

func TestLiveDelayedDeleteDoesNotRemoveRecreatedGeneration(t *testing.T) {
	url := os.Getenv("GO_TEST_ES_URL")
	if url == "" {
		t.Skip("set GO_TEST_ES_URL to an isolated Elasticsearch server")
	}
	client, err := elasticsearch.NewClient(elasticsearch.Config{Addresses: []string{url}, DisableRetry: true})
	if err != nil {
		t.Fatal(err)
	}
	name := "go-hardening-delete-" + uuid.NewString()
	manager := NewElasticsearchIndexManager(client, ElasticsearchIndexConfig{IndexName: name, AliasName: name + "-alias", Dimensions: 2})
	t.Cleanup(func() {
		resp, err := client.Indices.Delete([]string{name})
		if err == nil {
			_ = resp.Body.Close()
		}
	})
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	chunk := domain.RagChunk{ID: "chunk", DocumentID: "doc", Content: "recreated", ProcessingGeneration: 3}
	doc := domain.RagDocument{ID: "doc", ACLScope: "PUBLIC"}
	if err := manager.IndexChunk(ctx, doc, chunk, []float32{0.5, 0.5}, "test", "test"); err != nil {
		t.Fatal(err)
	}
	if err := manager.DeleteChunk(ctx, "chunk", 2); err != nil {
		t.Fatal(err)
	}
	resp, err := client.Get(name+"-alias", "chunk")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("late delete removed recreated vector: status=%d", resp.StatusCode)
	}
}
