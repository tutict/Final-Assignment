package com.tutict.finalassignmentcloud.reliability;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;

/** Positional JSON prevents delimiter collisions; only its digest is persisted. */
public final class CommandFingerprint {
    private static final JsonMapper MAPPER = JsonMapper.builder().findAndAddModules().build();
    private CommandFingerprint() { }
    public static String of(Object... values) {
        try {
            return LedgerFingerprint.fingerprint(MAPPER.writeValueAsString(values));
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Cannot fingerprint command", ex);
        }
    }
}
