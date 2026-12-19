package com.tutict.finalassignmentcloud.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LoginRateLimitGlobalFilterTest {

    @Test
    void oversizedBucketMapIsBoundedAndActiveContractUnchanged() throws Exception {
        LoginRateLimitGlobalFilter limiter = new LoginRateLimitGlobalFilter();
        for (int i = 0; i < 6_000; i++) {
            assertEquals(0L, limiter.reserve("random-user-" + i, "198.51.100." + (i % 200)));
        }
        Field accountsField = LoginRateLimitGlobalFilter.class.getDeclaredField("accounts");
        accountsField.setAccessible(true);
        Map<?, ?> accounts = (Map<?, ?>) accountsField.get(limiter);
        assertFalse(accounts.size() > 4_096,
                "stale login buckets must be bounded, got " + accounts.size());

        LoginRateLimitGlobalFilter fresh = new LoginRateLimitGlobalFilter();
        for (int i = 0; i < 8; i++) {
            assertEquals(0L, fresh.reserve("victim", "203.0.113.8"));
        }
        assertEquals(120L, fresh.reserve("victim", "203.0.113.8"));
    }

    @Test
    void ipBucketStillLocksAfterFortyAttempts() {
        LoginRateLimitGlobalFilter limiter = new LoginRateLimitGlobalFilter();
        for (int i = 0; i < 40; i++) {
            assertEquals(0L, limiter.reserve("user-" + i, "203.0.113.9"));
        }
        assertEquals(120L, limiter.reserve("user-40", "203.0.113.9"));
    }
}
