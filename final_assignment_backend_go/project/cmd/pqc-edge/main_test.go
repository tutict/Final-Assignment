package main

import (
	"crypto/tls"
	"crypto/x509"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func edgeClient(t *testing.T, server *httptest.Server, curves []tls.CurveID, version uint16) *http.Client {
	t.Helper()
	trusted := x509.NewCertPool()
	trusted.AddCert(server.Certificate())
	transport := &http.Transport{TLSClientConfig: &tls.Config{
		RootCAs: trusted, MinVersion: version, MaxVersion: version, CurvePreferences: curves,
	}}
	t.Cleanup(transport.CloseIdleConnections)
	return &http.Client{Transport: transport, Timeout: 5 * time.Second}
}

func TestHybridHandshakeAndSafeForwarding(t *testing.T) {
	seen := make(chan http.Header, 1)
	backend := httptest.NewServer(http.HandlerFunc(func(response http.ResponseWriter, request *http.Request) {
		seen <- request.Header.Clone()
		response.WriteHeader(http.StatusCreated)
		_, _ = io.Copy(response, request.Body)
	}))
	defer backend.Close()
	config, err := newEdgeServer(":0", backend.URL)
	if err != nil {
		t.Fatal(err)
	}
	edge := httptest.NewUnstartedServer(config.Handler)
	edge.TLS = config.TLSConfig
	edge.StartTLS()
	defer edge.Close()
	client := edgeClient(t, edge, []tls.CurveID{tls.X25519MLKEM768}, tls.VersionTLS13)
	request, err := http.NewRequest(http.MethodPost, edge.URL+"/api/refresh-token", strings.NewReader("opaque-token"))
	if err != nil {
		t.Fatal(err)
	}
	request.Header.Set("Authorization", "Bearer "+strings.Repeat("A", 5000))
	request.Header.Set("X-Forwarded-For", "203.0.113.99")
	request.Header.Set("X-Forwarded-Proto", "http")
	request.Header.Set("Forwarded", "for=203.0.113.99")
	response, err := client.Do(request)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	if response.TLS.Version != tls.VersionTLS13 || response.TLS.CurveID != tls.X25519MLKEM768 {
		t.Fatal("connection did not negotiate TLS 1.3 / X25519MLKEM768")
	}
	body, err := io.ReadAll(response.Body)
	if err != nil || string(body) != "opaque-token" || response.StatusCode != http.StatusCreated {
		t.Fatal("proxy changed the API response")
	}
	headers := <-seen
	if headers.Get("Authorization") != request.Header.Get("Authorization") {
		t.Fatal("ML-DSA token was truncated")
	}
	if strings.Contains(headers.Get("X-Forwarded-For"), "203.0.113.99") || headers.Get("Forwarded") != "" ||
		headers.Get("X-Forwarded-Proto") != "https" {
		t.Fatal("client controlled proxy identity")
	}
	if response.Header.Get("Strict-Transport-Security") == "" {
		t.Fatal("HSTS missing")
	}
}

func TestClassicalAndTls12ClientsCannotDowngrade(t *testing.T) {
	config, err := newEdgeServer(":0", "http://127.0.0.1:1")
	if err != nil {
		t.Fatal(err)
	}
	edge := httptest.NewUnstartedServer(config.Handler)
	edge.TLS = config.TLSConfig
	edge.StartTLS()
	defer edge.Close()
	for name, version := range map[string]uint16{"classical-tls13": tls.VersionTLS13, "tls12": tls.VersionTLS12} {
		t.Run(name, func(t *testing.T) {
			client := edgeClient(t, edge, []tls.CurveID{tls.X25519}, version)
			if response, err := client.Get(edge.URL); err == nil {
				response.Body.Close()
				t.Fatal("classical client downgraded the PQC-only endpoint")
			}
		})
	}
}

func TestFixedUpstreamValidation(t *testing.T) {
	for _, upstream := range []string{"", "file:///secret", "https://user:password@example.com", "http://example.com?redirect=evil", "http://example.com#fragment"} {
		if _, err := newEdgeServer(":0", upstream); err == nil {
			t.Fatalf("accepted unsafe upstream %q", upstream)
		}
	}
}
