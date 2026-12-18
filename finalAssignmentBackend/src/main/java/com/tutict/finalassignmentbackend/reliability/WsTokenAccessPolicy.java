package com.tutict.finalassignmentbackend.reliability;

/**
 * Gate for token checks on WebSocket ticket issuance and WebSocket upgrade.
 * Unlike plain read-path REST calls, revocation must be verified before a socket or ticket is
 * granted; when the revocation store cannot be consulted the request is shed instead of admitted.
 */
public final class WsTokenAccessPolicy {

    public enum Decision { ALLOW, DENY, SHED }

    private WsTokenAccessPolicy() {
    }

    public static Decision decide(BlacklistAccessPolicy.Verdict verdict) {
        if (verdict == BlacklistAccessPolicy.Verdict.REVOKED) {
            return Decision.DENY;
        }
        if (verdict == BlacklistAccessPolicy.Verdict.UNAVAILABLE) {
            return Decision.SHED;
        }
        return Decision.ALLOW;
    }
}
