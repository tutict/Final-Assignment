package com.tutict.finalassignmentcloud.common.realtime;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 基于 Redis 的 WebSocket 票据存储。
 *
 * 认证服务签发票据并写入 Redis（30 秒有效期），网关在 WebSocket 握手时一次性消费，
 * 因此票据在多实例部署下依然有效，且无法被重放。
 */
public class WsTicketStore {

    private final StringRedisTemplate redisTemplate;

    public WsTicketStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public IssuedTicket issue(String username, List<String> roles) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username is required to issue a WebSocket ticket");
        }
        String value = UUID.randomUUID().toString();
        WsTicketPayload payload = new WsTicketPayload(username, roles, generation(username));
        redisTemplate.opsForValue()
                .set(BusinessEventBus.ticketKey(value), payload.toJson(), BusinessEventBus.TICKET_TTL);
        return new IssuedTicket(value, payload.username(), payload.roles(),
                Instant.now().plus(BusinessEventBus.TICKET_TTL));
    }

    public WsTicketPayload consume(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String json = redisTemplate.opsForValue().getAndDelete(BusinessEventBus.ticketKey(value));
        WsTicketPayload payload = WsTicketPayload.fromJson(json);
        if (payload == null) {
            return null;
        }
        return isGenerationCurrent(payload.username(), payload.generation()) ? payload : null;
    }

    public boolean isGenerationCurrent(String username, String generation) {
        return generation != null && !generation.isBlank()
                && generation.equals(redisTemplate.opsForValue().get(BusinessEventBus.ticketGenerationKey(username)));
    }

    public void revokeUserTickets(String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username is required to revoke WebSocket tickets");
        }
        String generation = UUID.randomUUID().toString();
        redisTemplate.opsForValue().set(BusinessEventBus.ticketGenerationKey(username), generation);
        redisTemplate.convertAndSend(BusinessEventBus.WS_REVOCATION_CHANNEL,
                new WsTicketPayload(username, List.of(), generation).toJson());
    }

    private String generation(String username) {
        String key = BusinessEventBus.ticketGenerationKey(username);
        String current = redisTemplate.opsForValue().get(key);
        if (current != null) {
            return current;
        }
        String candidate = UUID.randomUUID().toString();
        if (Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, candidate))) {
            return candidate;
        }
        current = redisTemplate.opsForValue().get(key);
        if (current == null) {
            throw new IllegalStateException("WebSocket ticket generation is unavailable");
        }
        return current;
    }

    public record IssuedTicket(String value, String username, List<String> roles, Instant expiresAt) {
    }
}
