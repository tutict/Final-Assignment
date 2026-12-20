// pqc-edge terminates TLS 1.3 with X25519MLKEM768 and forwards to one configured backend.
package main

import (
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/signal"
	"syscall"
	"time"
)

func pqcTLSConfig() *tls.Config {
	return &tls.Config{
		MinVersion:       tls.VersionTLS13,
		CurvePreferences: []tls.CurveID{tls.X25519MLKEM768},
		// Each connection must perform a fresh hybrid exchange.
		SessionTicketsDisabled: true,
	}
}

func newEdgeServer(address, upstream string) (*http.Server, error) {
	target, err := url.Parse(upstream)
	if err != nil || target.Hostname() == "" || (target.Scheme != "http" && target.Scheme != "https") ||
		target.User != nil || target.RawQuery != "" || target.Fragment != "" {
		return nil, errors.New("upstream must be a fixed HTTP(S) URL without credentials, query or fragment")
	}
	proxy := &httputil.ReverseProxy{
		Rewrite: func(request *httputil.ProxyRequest) {
			request.SetURL(target)
			request.Out.Host = target.Host
			// ReverseProxy removes incoming Forwarded/X-Forwarded-* before Rewrite.
			request.SetXForwarded()
		},
		Transport: &http.Transport{
			DialContext:         (&net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
			TLSClientConfig:     pqcTLSConfig(),
			TLSHandshakeTimeout: 10 * time.Second,
			IdleConnTimeout:     90 * time.Second,
		},
		ErrorHandler: func(response http.ResponseWriter, request *http.Request, err error) {
			http.Error(response, "upstream unavailable", http.StatusBadGateway)
		},
	}
	return &http.Server{
		Addr: address,
		Handler: http.HandlerFunc(func(response http.ResponseWriter, request *http.Request) {
			response.Header().Set("Strict-Transport-Security", "max-age=31536000")
			proxy.ServeHTTP(response, request)
		}),
		TLSConfig:         pqcTLSConfig(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       90 * time.Second,
		MaxHeaderBytes:    32 * 1024, // ML-DSA-65 JWTs are larger than classical signatures.
		// No WriteTimeout: backend SSE and WebSocket streams can outlive a request.
	}, nil
}

func run() error {
	listen := flag.String("listen", ":8443", "TLS listen address")
	upstream := flag.String("upstream", "http://127.0.0.1:9080", "fixed backend URL")
	certificate := flag.String("tls-cert", "", "PEM certificate chain")
	privateKey := flag.String("tls-key", "", "PEM certificate private key")
	flag.Parse()
	if *certificate == "" || *privateKey == "" {
		return errors.New("tls-cert and tls-key are required")
	}
	server, err := newEdgeServer(*listen, *upstream)
	if err != nil {
		return err
	}
	identity, err := tls.LoadX509KeyPair(*certificate, *privateKey)
	if err != nil {
		return fmt.Errorf("load TLS identity: %w", err)
	}
	server.TLSConfig.Certificates = []tls.Certificate{identity}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		shutdown, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		if err := server.Shutdown(shutdown); err != nil {
			log.Printf("TLS edge shutdown: %v", err)
		}
	}()
	log.Printf("Serving TLS 1.3 / X25519MLKEM768 on %s", *listen)
	if err := server.ListenAndServeTLS("", ""); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}

func main() {
	if err := run(); err != nil {
		log.Fatal(err)
	}
}
