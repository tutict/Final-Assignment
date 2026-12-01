package handler

import "testing"

func TestLocalTimeNormalizationPreservesOpaqueJSON(t *testing.T) {
	in := []byte(`{"2026-12-01":"key","password":"2026-12-01","content":{"fineDate":"2026-12-01"},"id":9007199254740993,"fineDate":"2026-12-01"}`)
	want := `{"2026-12-01":"key","password":"2026-12-01","content":{"fineDate":"2026-12-01"},"id":9007199254740993,"fineDate":"2026-12-01T00:00:00+08:00"}`
	if got := string(normalizeLocalTimes(in)); got != want {
		t.Fatalf("opaque JSON changed: %s", got)
	}
}
