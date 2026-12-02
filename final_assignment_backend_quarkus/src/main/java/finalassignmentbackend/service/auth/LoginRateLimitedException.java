package finalassignmentbackend.service.auth;

public final class LoginRateLimitedException extends RuntimeException {
    private final long retryAfterSeconds;
    public LoginRateLimitedException(long retryAfterSeconds) {
        super("Login rate limited"); this.retryAfterSeconds = retryAfterSeconds;
    }
    public long retryAfterSeconds() { return retryAfterSeconds; }
}
