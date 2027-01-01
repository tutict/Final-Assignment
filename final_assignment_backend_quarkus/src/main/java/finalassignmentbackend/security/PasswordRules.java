package finalassignmentbackend.security;

import java.nio.charset.StandardCharsets;

/** New credentials only; existing account login keeps its historical policy. */
public final class PasswordRules {
    private PasswordRules() { }
    public static String requireNew(String raw) {
        if (raw == null || raw.isBlank() || raw.length() < 8
                || raw.length() > 100
                || raw.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("新密码须为8–100字符，UTF-8不超过72字节");
        }
        return raw;
    }
}
