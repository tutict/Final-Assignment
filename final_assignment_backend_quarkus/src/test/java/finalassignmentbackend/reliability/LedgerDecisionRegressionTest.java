package finalassignmentbackend.reliability;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LedgerDecisionRegressionTest {
    @Test void failedPayloadMismatchIsNotARetry() {
        assertEquals(LedgerIdempotencyDecider.Outcome.CONFLICT,
                LedgerIdempotencyDecider.decide(true,"FAILED","sha256:a","sha256:b",Duration.ZERO));
    }
    @Test void expiredPayloadMismatchIsNotARetry() {
        assertEquals(LedgerIdempotencyDecider.Outcome.CONFLICT,
                LedgerIdempotencyDecider.decide(true,"PROCESSING","sha256:a","sha256:b",Duration.ofMinutes(3)));
    }
    @Test void unknownLegacyFingerprintDoesNotProveSuccess() {
        assertEquals(LedgerIdempotencyDecider.Outcome.CONFLICT,
                LedgerIdempotencyDecider.decide(true,"SUCCESS","DONE","sha256:a",Duration.ZERO));
    }
}
