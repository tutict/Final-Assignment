package com.tutict.finalassignmentbackend.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WsTokenAccessPolicyTest {

    @Test
    void revokedTokenIsDenied() {
        assertThat(WsTokenAccessPolicy.decide(BlacklistAccessPolicy.Verdict.REVOKED))
                .isEqualTo(WsTokenAccessPolicy.Decision.DENY);
    }

    @Test
    void unavailableBlacklistShedsWithoutAdmittingTheToken() {
        assertThat(WsTokenAccessPolicy.decide(BlacklistAccessPolicy.Verdict.UNAVAILABLE))
                .isEqualTo(WsTokenAccessPolicy.Decision.SHED);
    }

    @Test
    void clearTokenIsAllowed() {
        assertThat(WsTokenAccessPolicy.decide(BlacklistAccessPolicy.Verdict.CLEAR))
                .isEqualTo(WsTokenAccessPolicy.Decision.ALLOW);
    }
}
