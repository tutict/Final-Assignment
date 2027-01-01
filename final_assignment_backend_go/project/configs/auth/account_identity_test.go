package auth

import (
	"github.com/golang-jwt/jwt/v5"
	"math"
	"testing"
	"time"
)

func TestSignedAccountIdentityForBothAlgorithms(t *testing.T) {
	ring, err := NewMlDsaKeyRing("stable", []KeyConfig{dsaKeys(t, "stable")}, "", "")
	if err != nil {
		t.Fatal(err)
	}
	for _, algorithm := range []Algorithm{AlgorithmHS256, AlgorithmMLDSA65} {
		t.Run(string(algorithm), func(t *testing.T) {
			p, err := NewTokenProvider(TokenProviderConfig{Algorithm: algorithm, Base64Secret: "signed-identity-secret-at-least-32-bytes", AccessTokenExpiration: time.Hour, MlDsaKeyRing: ring})
			if err != nil {
				t.Fatal(err)
			}
			for _, id := range []uint64{1, 9007199254740993, math.MaxUint64} {
				token, err := p.CreateToken("name", "USER", id)
				if err != nil {
					t.Fatal(err)
				}
				actual, err := p.GetAccountIDFromToken(token)
				if err != nil || actual != id {
					t.Fatalf("uid %d got %d: %v", id, actual, err)
				}
			}
			for _, value := range []any{nil, "0", "01", "-1", " 1", "18446744073709551616", float64(1)} {
				claims := p.baseClaims("name", "USER", time.Now())
				if value != nil {
					claims["uid"] = value
				}
				var token string
				if algorithm == AlgorithmMLDSA65 {
					token, err = BuildMLDSAToken(claims, ring)
				} else {
					token, err = jwt.NewWithClaims(jwt.SigningMethodHS256, claims).SignedString(p.secretKey)
				}
				if err != nil {
					t.Fatal(err)
				}
				if _, err := p.GetAccountIDFromToken(token); err == nil {
					t.Fatalf("accepted invalid uid %#v", value)
				}
			}
		})
	}
}
