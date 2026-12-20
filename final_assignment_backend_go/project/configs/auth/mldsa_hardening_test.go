package auth

import (
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"sync"
	"testing"
	"time"

	"github.com/cloudflare/circl/sign/mldsa/mldsa65"
	"github.com/golang-jwt/jwt/v5"
)

func dsaKeys(t *testing.T, kid string) KeyConfig {
	t.Helper()
	pk, sk, err := mldsa65.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	pub, err := pk.MarshalBinary()
	if err != nil {
		t.Fatal(err)
	}
	priv, err := sk.MarshalBinary()
	if err != nil {
		t.Fatal(err)
	}
	return KeyConfig{Kid: kid, PublicKey: base64.StdEncoding.EncodeToString(pub), PrivateKey: base64.StdEncoding.EncodeToString(priv)}
}

func TestMlDsaConfigRejectsInvalidEntries(t *testing.T) {
	good := dsaKeys(t, "stable")
	other := dsaKeys(t, "other")
	for name, entries := range map[string][]KeyConfig{
		"missing-kid":     {{PublicKey: good.PublicKey}},
		"invalid-public":  {{Kid: "broken", PublicKey: "not-base64"}},
		"invalid-private": {{Kid: "broken", PublicKey: good.PublicKey, PrivateKey: "invalid"}},
		"duplicate":       {good, good},
		"mismatched":      {{Kid: "broken", PublicKey: other.PublicKey, PrivateKey: good.PrivateKey}},
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := NewMlDsaKeyRing("", entries, "", ""); err == nil {
				t.Fatal("accepted invalid key configuration")
			}
		})
	}
	if _, err := NewMlDsaKeyRing("unknown", []KeyConfig{good}, "", ""); err == nil {
		t.Fatal("accepted unknown active kid")
	}
	if _, err := NewMlDsaKeyRing("", nil, good.PublicKey, ""); err == nil {
		t.Fatal("partial legacy keys created ephemeral keys")
	}
	if _, err := NewMlDsaKeyRing("", nil, "", good.PrivateKey); err == nil {
		t.Fatal("partial legacy keys created ephemeral keys")
	}
}

func TestMlDsaDefaultKidIsDeterministicAndVerifierCannotSign(t *testing.T) {
	first, second := dsaKeys(t, "first"), dsaKeys(t, "second")
	for i := 0; i < 10; i++ {
		ring, err := NewMlDsaKeyRing("", []KeyConfig{first, second}, "", "")
		if err != nil {
			t.Fatal(err)
		}
		if ring.ActiveKid() != "second" {
			t.Fatal("default active kid depends on map iteration")
		}
	}
	first.PrivateKey = ""
	verifier, err := NewMlDsaKeyRingWithPolicy("", []KeyConfig{first}, "", "", true)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := verifier.ActiveEntry(); err == nil {
		t.Fatal("verifier received signing authority")
	}
	if _, err := verifier.PublicKeyFor("unknown"); err == nil {
		t.Fatal("unknown kid fell back")
	}
}

func TestMlDsaPersistentPolicyAndKidHistory(t *testing.T) {
	if _, err := NewMlDsaKeyRingWithPolicy("", nil, "", "", true); err == nil {
		t.Fatal("persistent policy allowed ephemeral keys")
	}
	keys := dsaKeys(t, "stable")
	ring, err := NewMlDsaKeyRingWithPolicy("", []KeyConfig{keys}, "", "", true)
	if err != nil {
		t.Fatal(err)
	}
	pk, sk, err := mldsa65.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	if err := ring.Activate("next", sk, pk); err == nil {
		t.Fatal("persistent policy allowed in-memory rotation")
	}
	if _, err := NewTokenProvider(TokenProviderConfig{
		Algorithm: AlgorithmMLDSA65, AccessTokenExpiration: time.Hour, MlDsaKeyRing: ring,
		RequirePersistentKeys: true, MlDsaRotationEnabled: true,
	}); err == nil {
		t.Fatal("persistent policy allowed scheduled rotation")
	}
	dev, err := NewMlDsaKeyRing("", []KeyConfig{keys}, "", "")
	if err != nil {
		t.Fatal(err)
	}
	previous, err := dev.PublicKeyFor("stable")
	if err != nil {
		t.Fatal(err)
	}
	if err := dev.Activate("stable", sk, pk); err == nil {
		t.Fatal("reused kid overwrote history")
	}
	current, err := dev.PublicKeyFor("stable")
	if err != nil || current != previous {
		t.Fatal("verification history changed")
	}
}

func TestParseMlDsaKeysRejectsMalformedEnvironment(t *testing.T) {
	for _, raw := range []string{"kid", ":pub", "kid:", "kid:pub:priv:extra", "kid:pub,"} {
		if _, err := ParseMlDsaKeys(raw); err == nil {
			t.Fatalf("accepted malformed configuration %q", raw)
		}
	}
	keys, err := ParseMlDsaKeys(" first:pub:priv , second:pub ")
	if err != nil || len(keys) != 2 || keys[0].Kid != "first" || keys[1].PrivateKey != "" {
		t.Fatalf("valid configuration rejected: %v", err)
	}
}

func TestMlDsaSignedTimeClaimsFailClosed(t *testing.T) {
	ring, err := NewMlDsaKeyRing("", nil, "", "")
	if err != nil {
		t.Fatal(err)
	}
	for name, override := range map[string]jwt.MapClaims{
		"expired":       {"exp": time.Now().Unix()},
		"not-yet-valid": {"nbf": time.Now().Add(time.Hour).Unix()},
		"invalid-nbf":   {"nbf": "tomorrow"},
		"invalid-iat":   {"iat": "yesterday"},
		"future-iat":    {"iat": time.Now().Add(time.Hour).Unix()},
	} {
		t.Run(name, func(t *testing.T) {
			claims := jwt.MapClaims{"sub": "alice", "exp": time.Now().Add(time.Hour).Unix()}
			for key, value := range override {
				claims[key] = value
			}
			token, err := BuildMLDSAToken(claims, ring)
			if err != nil {
				t.Fatal(err)
			}
			if _, err := ParseMLDSAToken(token, ring); err == nil {
				t.Fatal("accepted invalid signed time claims")
			}
		})
	}
}

func TestMlDsaSigningSnapshotDuringConcurrentRotation(t *testing.T) {
	ring, err := NewMlDsaKeyRing("", nil, "", "")
	if err != nil {
		t.Fatal(err)
	}
	var wait sync.WaitGroup
	errors := make(chan error, 2)
	var tokens []string
	wait.Add(2)
	go func() {
		defer wait.Done()
		for i := 0; i < 128; i++ {
			token, err := BuildMLDSAToken(jwt.MapClaims{"sub": "alice", "exp": time.Now().Add(time.Hour).Unix()}, ring)
			if err != nil {
				errors <- err
				return
			}
			tokens = append(tokens, token)
		}
	}()
	go func() {
		defer wait.Done()
		for i := 0; i < 24; i++ {
			pk, sk, err := mldsa65.GenerateKey(rand.Reader)
			if err != nil {
				errors <- err
				return
			}
			if err := ring.Activate(fmt.Sprintf("rotation-%d", i), sk, pk); err != nil {
				errors <- err
				return
			}
		}
	}()
	wait.Wait()
	close(errors)
	for err := range errors {
		t.Fatal(err)
	}
	for _, token := range tokens {
		if _, err := ParseMLDSAToken(token, ring); err != nil {
			t.Fatalf("kid differs from the signing key: %v", err)
		}
	}
}
