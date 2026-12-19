package finalassignmentbackend.service.auth;

/** Authentication infrastructure failed; this is not an invalid credential. */
public final class AuthFailure extends RuntimeException {
    public AuthFailure(Throwable cause) { super("Authentication service unavailable", cause); }
}
