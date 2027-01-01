package rag

import "testing"

func TestAccountACLDoesNotReuseLegacyUsernameIdentity(t *testing.T) {
	account := NewAccountRagAccessContext(1, []string{"USER"})
	legacy := NewRagAccessContext("1", []string{"USER"})
	trusted := RagRetrievalResult{Metadata: map[string]any{"acl_scope": "USER", "acl_identity_kind": AccountIdentityKind, "acl_user_ids": []any{"1"}}}
	old := RagRetrievalResult{Metadata: map[string]any{"acl_scope": "USER", "acl_user_ids": []any{"1"}}}
	if !allowsRagResult(trusted, account) || allowsRagResult(old, account) || allowsRagResult(trusted, legacy) || !allowsRagResult(old, legacy) {
		t.Fatal("account and legacy ACL provenance was conflated")
	}
	if allowsRagResult(trusted, NewAccountRagAccessContext(0, nil)) {
		t.Fatal("anonymous account inherited private ACL")
	}
}
