package com.tutict.finalassignmentcloud.gateway.realtime;
import com.tutict.finalassignmentcloud.common.realtime.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class WsOriginConfigurationTest {
    @Test void defaultYamlOriginListIsActuallyBoundToHandshakeFilter() {
        WsTicketStore store=mock(WsTicketStore.class);
        when(store.consume("valid")).thenReturn(new WsTicketPayload("owner",List.of("ROLE_USER")));
        new ApplicationContextRunner().withInitializer(context->{
            try {
                new YamlPropertySourceLoader().load("gateway-default",new ClassPathResource("application.yml"))
                        .forEach(source->context.getEnvironment().getPropertySources().addLast(source));
            } catch(java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
        }).withBean(WsTicketStore.class,()->store).withBean(WsTicketHandshakeFilter.class).run(context->{
            MockServerWebExchange exchange=MockServerWebExchange.from(MockServerHttpRequest
                    .get("/eventbus/websocket?ws_ticket=valid").header("Origin","http://localhost:5173").build());
            AtomicBoolean reached=new AtomicBoolean();
            context.getBean(WsTicketHandshakeFilter.class).filter(exchange,request->{
                reached.set(true);return Mono.empty();
            }).block();
            assertTrue(reached.get(),"configured YAML origin must reach authenticated handler");
        });
    }
}
