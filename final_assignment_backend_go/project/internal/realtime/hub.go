package realtime

import (
	"errors"
	"sync"
	"sync/atomic"
)

// Hub delivers best-effort events to authenticated, individual recipients.
// Slow connections close and refresh their read models when reconnecting.
type Hub struct {
	mu          sync.Mutex
	subscribers map[uint64]map[chan any]struct{}
}

var Default = NewHub()
var failures atomic.Int64

func NewHub() *Hub       { return &Hub{subscribers: map[uint64]map[chan any]struct{}{}} }
func FailedCount() int64 { return failures.Load() }
func (h *Hub) Subscribe(accountID uint64) (<-chan any, func()) {
	channel := make(chan any, 32)
	h.mu.Lock()
	if h.subscribers[accountID] == nil {
		h.subscribers[accountID] = map[chan any]struct{}{}
	}
	h.subscribers[accountID][channel] = struct{}{}
	h.mu.Unlock()
	return channel, func() {
		h.mu.Lock()
		defer h.mu.Unlock()
		if _, ok := h.subscribers[accountID][channel]; ok {
			delete(h.subscribers[accountID], channel)
			close(channel)
		}
		if len(h.subscribers[accountID]) == 0 {
			delete(h.subscribers, accountID)
		}
	}
}
func (h *Hub) Publish(accountID uint64, event any) error {
	if accountID == 0 {
		return errors.New("event recipient is required")
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	var err error
	for channel := range h.subscribers[accountID] {
		select {
		case channel <- event:
		default:
			delete(h.subscribers[accountID], channel)
			close(channel)
			failures.Add(1)
			err = errors.New("business event connection is too slow")
		}
	}
	return err
}
