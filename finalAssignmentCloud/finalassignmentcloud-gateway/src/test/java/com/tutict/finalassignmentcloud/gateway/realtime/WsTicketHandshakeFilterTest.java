package com.tutict.finalassignmentcloud.gateway.realtime;

import com.tutict.finalassignmentcloud.common.realtime.WsTicketPayload;
import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class WsTicketHandshakeFilterTest {

    @Test
    void missingAndInvalidTicketsReturn401WithoutCallingChain() {
        WsTicketStore store = mock(WsTicketStore.class);
        WsTicketHandshakeFilter filter = filter(store);
        for (String path : List.of("/eventbus/websocket", "/eventbus/websocket?ws_ticket=expired")) {
            MockServerWebExchange exchange = exchange(path);
            WebFilterChain chain = mock(WebFilterChain.class);

            filter.filter(exchange, chain).block(Duration.ofSeconds(3));

            assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
            assertTrue(exchange.getResponse().getBodyAsString().block().contains("UNAUTHORIZED"));
            verifyNoInteractions(chain);
        }
    }

    @Test
    void validTicketWithEmptyVoidChainIsNotRejected() {
        WsTicketStore store = mock(WsTicketStore.class);
        when(store.consume("valid")).thenReturn(new WsTicketPayload("alice", List.of("ROLE_USER")));
        MockServerWebExchange exchange = exchange("/eventbus/websocket?ws_ticket=valid");
        WebFilterChain chain = ex -> ex.getPrincipal().doOnNext(principal ->
                assertEquals("alice", principal.getName())).then();

        filter(store).filter(exchange, chain).block(Duration.ofSeconds(3));

        assertNull(exchange.getResponse().getStatusCode());
        assertFalse(exchange.getResponse().isCommitted());
        verify(store).consume("valid");
    }

    @Test
    void lookupFailureReturns503ButDownstreamErrorIsPreserved() {
        WsTicketStore store = mock(WsTicketStore.class);
        when(store.consume("valid")).thenThrow(new IllegalStateException("redis down"));
        MockServerWebExchange exchange = exchange("/eventbus/websocket?ws_ticket=valid");
        WebFilterChain chain = mock(WebFilterChain.class);
        filter(store).filter(exchange, chain).block(Duration.ofSeconds(3));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);

        doReturn(new WsTicketPayload("alice", List.of())).when(store).consume("valid");
        IllegalStateException downstream = new IllegalStateException("handler failed");
        assertSame(downstream, assertThrows(IllegalStateException.class, () ->
                filter(store).filter(exchange("/eventbus/websocket?ws_ticket=valid"),
                        ex -> Mono.error(downstream)).block(Duration.ofSeconds(3))));
    }

    private static WsTicketHandshakeFilter filter(WsTicketStore store) {
        return new WsTicketHandshakeFilter(store, List.of("https://app.example"));
    }

    private static MockServerWebExchange exchange(String path) {
        return MockServerWebExchange.from(MockServerHttpRequest.get(path)
                .header(HttpHeaders.ORIGIN, "https://app.example").build());
    }
}
