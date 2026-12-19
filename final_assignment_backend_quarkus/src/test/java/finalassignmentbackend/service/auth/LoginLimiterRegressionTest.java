package finalassignmentbackend.service.auth;

import finalassignmentbackend.testutil.AuthTestFixture;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoginLimiterRegressionTest {
    @Test void ipRejectedRequestsCannotAllocateNewAccountBuckets() throws Exception {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter();
        for (int i=0; i<41; i++) limiter.reserve("seed-" + i, "127.0.0.7");
        Map<?,?> accounts = (Map<?,?>) AuthTestFixture.get(limiter, "accounts"); int before = accounts.size();
        for (int i=0; i<2000; i++) assertTrue(limiter.reserve("blocked-" + i, "127.0.0.7") > 0);
        assertEquals(before, accounts.size());
    }
    @Test void capacityRejectsNewBucketsAndExpiresInactiveOnes() {
        AtomicLong now = new AtomicLong(1_000_000L);
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(now::get, 2);
        assertEquals(0, limiter.reserve("first", "127.0.0.1"));
        assertEquals(0, limiter.reserve("second", "127.0.0.2"));
        assertTrue(limiter.reserve("third", "127.0.0.3") > 0);
        now.addAndGet(180_001L);
        assertEquals(0, limiter.reserve("third", "127.0.0.3"));
    }
    @Test void activeAccountLocksAreNotEvictedToAdmitANewAccount() {
        AtomicLong now = new AtomicLong(1_000_000L);
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(now::get, 2);
        for (int i=0; i<8; i++) assertEquals(0, limiter.reserve("first", "127.0.0.1"));
        assertTrue(limiter.reserve("first", "127.0.0.1") > 0);
        assertEquals(0, limiter.reserve("second", "127.0.0.2"));
        assertTrue(limiter.reserve("third", "127.0.0.1") > 0);
        assertTrue(limiter.reserve("first", "127.0.0.1") > 0);
    }
}
