package com.tutict.finalassignmentcloud.config.security;

import java.nio.charset.StandardCharsets;

/** New credentials only; historical login values must be preserved. */
public final class PasswordRules {
    private PasswordRules() { }
    public static void requireNew(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) < 8
                || value.codePointCount(0, value.length()) > 100
                || value.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("新密码须为8–100字符，UTF-8编码不超过72字节");
        }
    }
}
