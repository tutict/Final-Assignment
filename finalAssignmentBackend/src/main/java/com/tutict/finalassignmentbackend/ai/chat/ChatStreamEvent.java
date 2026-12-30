package com.tutict.finalassignmentbackend.ai.chat;

import java.time.Instant;
import java.util.Map;

public record ChatStreamEvent(
        String type,
        String sessionKey,
        String messageId,
        String token,
        Object payload,
        Instant timestamp
) {
    public static ChatStreamEvent session(String sessionKey, String messageId, Object payload) {
        return new ChatStreamEvent(
                ChatStreamEventType.SESSION.wireName(),
                sessionKey,
                messageId,
                null,
                payload,
                Instant.now()
        );
    }

    public static ChatStreamEvent token(String sessionKey, String messageId, String token) {
        return new ChatStreamEvent(
                ChatStreamEventType.TOKEN.wireName(),
                sessionKey,
                messageId,
                token,
                null,
                Instant.now()
        );
    }

    public static ChatStreamEvent done(String sessionKey, String messageId) {
        return new ChatStreamEvent(
                ChatStreamEventType.DONE.wireName(),
                sessionKey,
                messageId,
                null,
                null,
                Instant.now()
        );
    }

    public static ChatStreamEvent error(String sessionKey, String messageId, String message) {
        return error(sessionKey, messageId, message, "model_unavailable");
    }

    public static ChatStreamEvent error(String sessionKey, String messageId, String message, String reason) {
        String errorMessage = message == null || message.isBlank()
                ? "AI stream failed"
                : message;
        return new ChatStreamEvent(
                ChatStreamEventType.ERROR.wireName(),
                sessionKey,
                messageId,
                null,
                Map.of("message", errorMessage, "isFallback", "model_unavailable".equals(reason), "reason", reason),
                Instant.now()
        );
    }

    public static ChatStreamEvent keepalive(String sessionKey, String messageId) {
        return new ChatStreamEvent(
                ChatStreamEventType.KEEPALIVE.wireName(),
                sessionKey,
                messageId,
                null,
                null,
                Instant.now()
        );
    }

    public static ChatStreamEvent queue(String sessionKey, String messageId, int position) {
        return new ChatStreamEvent(
                ChatStreamEventType.QUEUE.wireName(),
                sessionKey,
                messageId,
                null,
                Map.of("position", position),
                Instant.now()
        );
    }

    public static ChatStreamEvent payload(String type, String sessionKey, String messageId, Object payload) {
        return new ChatStreamEvent(
                type,
                sessionKey,
                messageId,
                null,
                payload,
                Instant.now()
        );
    }
}
