package com.tutict.finalassignmentbackend.security;
import java.nio.charset.StandardCharsets;
public final class PasswordRules {
    public static final int MIN_LENGTH=8;
    public static final int MAX_LENGTH=100;
    public static final int MAX_UTF8_BYTES=72;
    private PasswordRules() {}
    public static boolean validNew(String value) {
        return value!=null&&!value.isBlank()&&value.length()>=MIN_LENGTH&&value.length()<=MAX_LENGTH
                &&value.getBytes(StandardCharsets.UTF_8).length<=MAX_UTF8_BYTES;
    }
    public static void requireNew(String value) {
        if(!validNew(value)) throw new IllegalArgumentException("新密码须为8–100字符，UTF-8编码不超过72字节");
    }
}
