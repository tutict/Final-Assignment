package finalassignmentbackend.reliability;

import java.time.Duration;

public final class LedgerIdempotencyDecider {

    public static final Duration PROCESSING_TTL = Duration.ofMinutes(2);

    public enum Outcome {
        INSERT, REPLAY, CONFLICT, IN_PROGRESS, RETRY
    }

    private LedgerIdempotencyDecider() {
    }

    public static Outcome decide(boolean exists, String status, String storedParams, String incomingFingerprint, Duration age) {
        if (!exists) {
            return Outcome.INSERT;
        }
        if (!samePayload(storedParams, incomingFingerprint)) return Outcome.CONFLICT;
        String normalized = status == null ? "" : status.trim();
        if ("FAILED".equalsIgnoreCase(normalized)) {
            return Outcome.RETRY;
        }
        if ("PROCESSING".equalsIgnoreCase(normalized)) {
            return (age != null && age.compareTo(PROCESSING_TTL) >= 0) ? Outcome.RETRY : Outcome.IN_PROGRESS;
        }
        if ("SUCCESS".equalsIgnoreCase(normalized)) {
            return Outcome.REPLAY;
        }
        return Outcome.CONFLICT;
    }

    private static boolean samePayload(String storedParams, String incomingFingerprint) {
        return incomingFingerprint != null && !incomingFingerprint.isBlank()
                && storedParams != null && !storedParams.isBlank() && storedParams.equals(incomingFingerprint);
    }
}
