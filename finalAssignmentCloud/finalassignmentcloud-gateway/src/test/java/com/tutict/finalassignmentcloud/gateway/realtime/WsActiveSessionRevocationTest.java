package com.tutict.finalassignmentcloud.gateway.realtime;

import com.tutict.finalassignmentcloud.common.realtime.BusinessEventBus;
import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import com.tutict.finalassignmentcloud.common.realtime.WsTicketPayload;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.reactive.socket.*;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WsActiveSessionRevocationTest {
    @Test
    void realLogoutNotificationClosesEstablishedSocket() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.subscriber = new BusinessEventSubscriber(fixture.handler, fixture.connection);
            fixture.subscriber.afterPropertiesSet();
            fixture.store.revokeUserTickets(fixture.user);
            assertTrue(fixture.closed.await(3, TimeUnit.SECONDS), "gateway must consume the Redis logout notification");
            assertEquals(0, fixture.handler.activeSessionCount());
            verify(fixture.session).close(CloseStatus.POLICY_VIOLATION);
        }
    }

    @Test
    void missedNotificationCannotLeaveAConnectionReceivingEvents() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.store.revokeUserTickets(fixture.user);
            fixture.handler.pushToUser(fixture.user, "{\"type\":\"PRIVATE\"}");
            assertEquals(0, fixture.sent.get(), "each push must recheck the authoritative generation");
            assertTrue(fixture.closed.await(3, TimeUnit.SECONDS));
        }
    }

    @Test
    void delayedOldNotificationDoesNotCloseTheCurrentGeneration() throws Exception {
        try (Fixture fixture = new Fixture()) {
            var message = mock(org.springframework.data.redis.connection.Message.class);
            when(message.getChannel()).thenReturn(BusinessEventBus.WS_REVOCATION_CHANNEL.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            when(message.getBody()).thenReturn(new WsTicketPayload(fixture.user, List.of(), "older-generation")
                    .toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            new BusinessEventSubscriber(fixture.handler, null).onMessage(message, null);
            assertEquals(1, fixture.handler.activeSessionCount());
            assertEquals(1, fixture.closed.getCount());
            fixture.handler.pushToUser(fixture.user, "{\"type\":\"CURRENT\"}");
            assertEquals(1, fixture.sent.get());
        }
    }

    @Test
    void logoutBetweenAuthenticationAndRegistrationCannotLeaveAnOldSocket() throws Exception {
        var current = new java.util.concurrent.atomic.AtomicBoolean(true);
        var reads = new AtomicInteger();
        CountDownLatch firstRead = new CountDownLatch(1);
        CountDownLatch registrationAllowed = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        WsTicketStore tickets = mock(WsTicketStore.class);
        when(tickets.isGenerationCurrent("alice", "old")).thenAnswer(call -> {
            boolean observed = current.get();
            if (reads.incrementAndGet() == 1) {
                firstRead.countDown();
                assertTrue(registrationAllowed.await(3, TimeUnit.SECONDS));
            }
            return observed;
        });
        BusinessWebSocketHandler handler = new BusinessWebSocketHandler(tickets);
        WebSocketSession socket = mock(WebSocketSession.class);
        HandshakeInfo handshake = mock(HandshakeInfo.class);
        when(handshake.getPrincipal()).thenReturn(Mono.just(new WsPrincipal("alice", List.of(), "old")));
        when(socket.getHandshakeInfo()).thenReturn(handshake);
        when(socket.receive()).thenReturn(Flux.never());
        when(socket.close(any(CloseStatus.class))).thenReturn(Mono.fromRunnable(closed::countDown));
        Disposable subscription = handler.handle(socket).subscribe();
        try {
            assertTrue(firstRead.await(3, TimeUnit.SECONDS));
            current.set(false);
            handler.revokeUserSessions("alice");
            registrationAllowed.countDown();
            assertTrue(closed.await(3, TimeUnit.SECONDS), "registration must recheck a logout that arrived before it");
            assertEquals(0, handler.activeSessionCount());
        } finally {
            registrationAllowed.countDown();
            subscription.dispose();
        }
    }

    private static final class Fixture implements AutoCloseable {
        final String user = "ws-active-test-" + UUID.randomUUID();
        final LettuceConnectionFactory connection;
        final StringRedisTemplate template;
        final WsTicketStore store;
        final BusinessWebSocketHandler handler;
        final WebSocketSession session = mock(WebSocketSession.class);
        final CountDownLatch closed = new CountDownLatch(1);
        final AtomicInteger sent = new AtomicInteger();
        final String ticket;
        final Disposable subscription;
        BusinessEventSubscriber subscriber;
        Fixture() throws InterruptedException {
            int port = Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6379"));
            connection = new LettuceConnectionFactory("127.0.0.1", port);
            connection.afterPropertiesSet();
            connection.start();
            template = new StringRedisTemplate(connection);
            store = new WsTicketStore(template);
            ticket = store.issue(user, List.of("ROLE_USER")).value();
            handler = new BusinessWebSocketHandler(store);
            HandshakeInfo handshake = mock(HandshakeInfo.class);
            String generation = template.opsForValue().get(BusinessEventBus.ticketGenerationKey(user));
            when(handshake.getPrincipal()).thenReturn(Mono.just(new WsPrincipal(user, List.of("ROLE_USER"), generation)));
            when(session.getHandshakeInfo()).thenReturn(handshake);
            CountDownLatch receiving = new CountDownLatch(1);
            when(session.receive()).thenAnswer(call -> { receiving.countDown(); return Flux.never(); });
            when(session.isOpen()).thenReturn(true);
            when(session.textMessage(anyString())).thenAnswer(call -> new WebSocketMessage(WebSocketMessage.Type.TEXT,
                    new DefaultDataBufferFactory().wrap(call.getArgument(0, String.class).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            when(session.send(any())).thenAnswer(call -> { sent.incrementAndGet(); return Mono.empty(); });
            when(session.close(any(CloseStatus.class))).thenReturn(Mono.fromRunnable(closed::countDown));
            subscription = handler.handle(session).subscribe();
            assertTrue(receiving.await(3, TimeUnit.SECONDS));
            assertEquals(1, handler.activeSessionCount());
        }
        @Override public void close() throws Exception {
            subscription.dispose();
            if (subscriber != null) subscriber.destroy();
            template.delete(List.of(BusinessEventBus.ticketGenerationKey(user), BusinessEventBus.ticketKey(ticket)));
            connection.destroy();
        }
    }
}
