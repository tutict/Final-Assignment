package com.tutict.finalassignmentcloud.gateway.realtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentcloud.common.realtime.WsTicketPayload;
import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.socket.HandshakeInfo;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class BusinessWebSocketDispatchTest {

    @Test
    void blankTargetIsDroppedInsteadOfBroadcast() {
        BusinessWebSocketHandler handler = handler();
        AtomicInteger sent = new AtomicInteger();
        WebSocketSession session = session("alice", sent);

        register(handler, session);
        assertEquals(1, handler.activeSessionCount());

        handler.pushToUser("", "{\"type\":\"LEAK\"}");
        handler.pushToUser(null, "{\"type\":\"LEAK\"}");
        handler.pushToUser("   ", "{\"type\":\"LEAK\"}");

        assertEquals(0, sent.get(), "blank target must not broadcast to connected sessions");
    }

    @Test
    void targetUserStillReceivesEvent() {
        BusinessWebSocketHandler handler = handler();
        AtomicInteger aliceSent = new AtomicInteger();
        AtomicInteger bobSent = new AtomicInteger();
        register(handler, session("alice", aliceSent));
        register(handler, session("bob", bobSent));

        handler.pushToUser("alice", "{\"type\":\"PAYMENT_STATUS_CHANGED\"}");

        assertEquals(1, aliceSent.get());
        assertEquals(0, bobSent.get());
    }

    @Test
    void subscriberDropsEventWithoutTarget() {
        BusinessWebSocketHandler handler = mock(BusinessWebSocketHandler.class);
        BusinessEventSubscriber subscriber = new BusinessEventSubscriber(handler, null);

        subscriber.onMessage(message("{\"event\":{\"type\":\"PAYMENT_STATUS_CHANGED\"}}"), null);

        verify(handler, never()).pushToUser(anyString(), anyString());
    }

    @Test
    void subscriberDispatchesEventWithTarget() {
        BusinessWebSocketHandler handler = mock(BusinessWebSocketHandler.class);
        BusinessEventSubscriber subscriber = new BusinessEventSubscriber(handler, null);

        subscriber.onMessage(message("{\"target\":\"alice\",\"event\":{\"type\":\"PAYMENT_STATUS_CHANGED\"}}"), null);

        verify(handler).pushToUser(org.mockito.ArgumentMatchers.eq("alice"), anyString());
    }

    @Test
    void originAllowlistEmptyFailsClosed() {
        WsTicketHandshakeFilter filter = new WsTicketHandshakeFilter(mock(WsTicketStore.class), List.of());
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/eventbus/websocket?ws_ticket=t")
                        .header(HttpHeaders.ORIGIN, "https://evil.example").build());
        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.FORBIDDEN, exchange.getResponse().getStatusCode());
        verify(chain, never()).filter(any());
    }

    @Test
    void allowedOriginPassesOriginGate() {
        WsTicketStore store = mock(WsTicketStore.class);
        when(store.consume("t")).thenReturn(new WsTicketPayload("alice", List.of("ROLE_USER")));
        WsTicketHandshakeFilter filter = new WsTicketHandshakeFilter(store, List.of("https://app.example"));
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/eventbus/websocket?ws_ticket=t")
                        .header(HttpHeaders.ORIGIN, "https://app.example").build());
        WebFilterChain chain = mock(WebFilterChain.class);
        when(chain.filter(any())).thenReturn(Mono.empty());

        filter.filter(exchange, chain).block();

        assertTrue(exchange.getResponse().getStatusCode() == null
                || exchange.getResponse().getStatusCode().is2xxSuccessful());
        verify(chain).filter(any());
    }

    private static WebSocketSession session(String username, AtomicInteger sent) {
        WebSocketSession session = mock(WebSocketSession.class);
        HandshakeInfo info = mock(HandshakeInfo.class);
        when(info.getPrincipal()).thenReturn(Mono.just(new WsPrincipal(username, List.of("ROLE_USER"), "test-generation")));
        when(session.getHandshakeInfo()).thenReturn(info);
        when(session.receive()).thenReturn(Flux.never());
        when(session.isOpen()).thenReturn(true);
        when(session.textMessage(anyString())).thenAnswer(invocation ->
                new WebSocketMessage(WebSocketMessage.Type.TEXT,
                        new DefaultDataBufferFactory().wrap(invocation.getArgument(0, String.class)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        when(session.send(any())).thenAnswer(invocation -> {
            sent.incrementAndGet();
            return Mono.empty();
        });
        return session;
    }

    private static org.springframework.data.redis.connection.Message message(String body) {
        org.springframework.data.redis.connection.Message message =
                mock(org.springframework.data.redis.connection.Message.class);
        when(message.getBody()).thenReturn(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return message;
    }

    private static BusinessWebSocketHandler handler() {
        WsTicketStore tickets = mock(WsTicketStore.class);
        when(tickets.isGenerationCurrent(anyString(), anyString())).thenReturn(true);
        return new BusinessWebSocketHandler(tickets);
    }

    private static void register(BusinessWebSocketHandler handler, WebSocketSession session) {
        java.util.concurrent.CountDownLatch receiving = new java.util.concurrent.CountDownLatch(1);
        when(session.receive()).thenAnswer(call -> {
            receiving.countDown();
            return Flux.never();
        });
        handler.handle(session).subscribe();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() ->
                assertTrue(receiving.await(3, java.util.concurrent.TimeUnit.SECONDS)));
    }
}
