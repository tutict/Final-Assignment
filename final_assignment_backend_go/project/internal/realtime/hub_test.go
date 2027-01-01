package realtime

import "testing"

func TestHubIsolatesRecipientsAndDisconnectsSlowConsumer(t *testing.T) {
	h := NewHub()
	owner, cancel := h.Subscribe(uint64(1))
	defer cancel()
	other, stop := h.Subscribe(uint64(2))
	defer stop()
	if err := h.Publish(uint64(1), "event"); err != nil {
		t.Fatal(err)
	}
	if got := <-owner; got != "event" {
		t.Fatal(got)
	}
	select {
	case got := <-other:
		t.Fatalf("recipient leaked: %v", got)
	default:
	}
	for i := 0; i < 32; i++ {
		if err := h.Publish(uint64(1), i); err != nil {
			t.Fatal(err)
		}
	}
	if err := h.Publish(uint64(1), "overflow"); err == nil {
		t.Fatal("slow connection was not rejected")
	}
	for range owner {
	}
}
