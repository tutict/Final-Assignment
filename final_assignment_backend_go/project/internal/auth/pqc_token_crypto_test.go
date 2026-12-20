package auth

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"encoding/binary"
	"strings"
	"testing"

	"github.com/cloudflare/circl/kem"
	"github.com/cloudflare/circl/kem/mlkem/mlkem768"
)

func kemKeys(t testing.TB) (kem.PublicKey, string, string) {
	t.Helper()
	pk, sk, err := mlkem768.Scheme().GenerateKeyPair()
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
	return pk, base64.StdEncoding.EncodeToString(pub), base64.StdEncoding.EncodeToString(priv)
}

func TestPqcKeyConfigurationFailsClosed(t *testing.T) {
	_, pub, priv := kemKeys(t)
	_, otherPub, _ := kemKeys(t)
	for name, keys := range map[string][2]string{
		"public-only": {pub, ""}, "private-only": {"", priv},
		"invalid": {"not-base64", "not-base64"}, "mismatched": {otherPub, priv},
		"persistent-missing": {"", ""},
	} {
		t.Run(name, func(t *testing.T) {
			if _, err := NewPqcTokenCryptoWithPolicy(keys[0], keys[1], true); err == nil {
				t.Fatal("invalid configuration must not create an ephemeral key")
			}
		})
	}
}

func TestPqcPersistentKeysReadLegacyCiphertextAfterRestart(t *testing.T) {
	pk, pub, priv := kemKeys(t)
	first, err := NewPqcTokenCryptoWithPolicy(pub, priv, true)
	if err != nil {
		t.Fatal(err)
	}
	stored, err := first.Encrypt("refresh-token-交通")
	if err != nil {
		t.Fatal(err)
	}
	restarted, err := NewPqcTokenCryptoWithPolicy(pub, priv, true)
	if err != nil {
		t.Fatal(err)
	}
	for _, blob := range []string{stored, legacyKemEnvelope(t, pk, "refresh-token-交通")} {
		raw, err := restarted.Decrypt(blob)
		if err != nil || raw != "refresh-token-交通" {
			t.Fatalf("legacy envelope lost after restart: %q, %v", raw, err)
		}
	}
}

func legacyKemEnvelope(t *testing.T, pk kem.PublicKey, raw string) string {
	t.Helper()
	enc, key, err := mlkem768.Scheme().Encapsulate(pk)
	if err != nil {
		t.Fatal(err)
	}
	defer clear(key)
	block, err := aes.NewCipher(key)
	if err != nil {
		t.Fatal(err)
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		t.Fatal(err)
	}
	nonce := make([]byte, 12)
	if _, err := rand.Read(nonce); err != nil {
		t.Fatal(err)
	}
	blob := make([]byte, 4)
	binary.BigEndian.PutUint32(blob, uint32(len(enc)))
	blob = append(blob, enc...)
	blob = append(blob, nonce...)
	blob = append(blob, gcm.Seal(nil, nonce, []byte(raw), nil)...)
	return base64.StdEncoding.EncodeToString(blob)
}

func TestPqcRejectsCorruptEnvelopes(t *testing.T) {
	service, err := NewPqcTokenCrypto("", "")
	if err != nil {
		t.Fatal(err)
	}
	for _, prefix := range []uint32{0, 1087, 1089, 0x7fffffff, 0xffffffff} {
		blob := make([]byte, minEnvelopeBytes)
		binary.BigEndian.PutUint32(blob, prefix)
		if _, err := service.Decrypt(base64.StdEncoding.EncodeToString(blob)); err == nil {
			t.Fatalf("accepted invalid KEM length %d", prefix)
		}
	}
	for _, malformed := range []string{"", "AAAA", "invalid-base64", strings.Repeat("A", maxEnvelopeBase64+4)} {
		if _, err := service.Decrypt(malformed); err == nil {
			t.Fatal("accepted invalid envelope")
		}
	}
	encoded, err := service.Encrypt("refresh-token")
	if err != nil {
		t.Fatal(err)
	}
	original, err := base64.StdEncoding.DecodeString(encoded)
	if err != nil {
		t.Fatal(err)
	}
	for _, offset := range []int{4, 4 + mlkem768.CiphertextSize, len(original) - 1} {
		changed := append([]byte(nil), original...)
		changed[offset] ^= 1
		if _, err := service.Decrypt(base64.StdEncoding.EncodeToString(changed)); err == nil {
			t.Fatalf("accepted tampering at %d", offset)
		}
	}
}

func TestPqcPlaintextBoundaryUsesBytes(t *testing.T) {
	service, err := NewPqcTokenCrypto("", "")
	if err != nil {
		t.Fatal(err)
	}
	for _, raw := range []string{"", strings.Repeat("界", 5461)} {
		blob, err := service.Encrypt(raw)
		if err != nil {
			t.Fatal(err)
		}
		got, err := service.Decrypt(blob)
		if err != nil || got != raw {
			t.Fatalf("roundtrip failed: %v", err)
		}
	}
	if _, err := service.Encrypt(strings.Repeat("界", 5462)); err == nil {
		t.Fatal("accepted oversized UTF-8 plaintext")
	}
}

func FuzzPqcDecrypt(f *testing.F) {
	service, err := NewPqcTokenCrypto("", "")
	if err != nil {
		f.Fatal(err)
	}
	valid, err := service.Encrypt("seed")
	if err != nil {
		f.Fatal(err)
	}
	for _, seed := range []string{"", "AAAA", "////", valid} {
		f.Add(seed)
	}
	f.Fuzz(func(t *testing.T, blob string) { _, _ = service.Decrypt(blob) })
}
