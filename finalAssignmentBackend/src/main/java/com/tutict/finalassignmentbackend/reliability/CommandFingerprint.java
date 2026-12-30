package com.tutict.finalassignmentbackend.reliability;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

public final class CommandFingerprint {
    private static final ObjectMapper JSON = new ObjectMapper();
    private CommandFingerprint() {}
    public static String of(Object value) {
        try { return LedgerBodyFingerprint.sha256(JSON.writeValueAsString(canonical(value))); }
        catch (Exception error) { throw new IllegalArgumentException("Cannot fingerprint command", error); }
    }
    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            var sorted = new TreeMap<String, Object>();
            map.forEach((key, item) -> sorted.put(String.valueOf(key), canonical(item))); return sorted;
        }
        if (value instanceof Collection<?> collection) return collection.stream().map(CommandFingerprint::canonical).toList();
        if (value instanceof BigDecimal decimal) return decimal.stripTrailingZeros().toPlainString();
        return value;
    }
}
