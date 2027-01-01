package com.tutict.finalassignmentcloud.gateway.realtime;

import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * WebSocket 握手鉴权。
 *
 * 握手时校验一次性票据（Redis 中存储，GETDEL 消费），校验通过后把身份写入
 * exchange 的 Principal，供 BusinessWebSocketHandler 读取。
 * 校验失败直接返回 401，不会完成协议升级。
 */
@Component
public class WsTicketHandshakeFilter implements WebFilter, Ordered {

    static final String PATH = "/eventbus/websocket";
    static final String TICKET_PARAM = "ws_ticket";

    private static final Logger log = LoggerFactory.getLogger(WsTicketHandshakeFilter.class);

    private final WsTicketStore ticketStore;
    private final List<String> allowedOrigins;

    @org.springframework.beans.factory.annotation.Autowired
    public WsTicketHandshakeFilter(WsTicketStore ticketStore, org.springframework.core.env.Environment environment) {
        this(ticketStore, org.springframework.boot.context.properties.bind.Binder.get(environment)
                .bind("app.websocket.allowed-origins",
                        org.springframework.boot.context.properties.bind.Bindable.listOf(String.class))
                .orElse(List.of()));
    }

    public WsTicketHandshakeFilter(WsTicketStore ticketStore, List<String> allowedOrigins) {
        this.ticketStore = ticketStore;
        this.allowedOrigins = allowedOrigins == null ? List.of() : allowedOrigins.stream()
                .filter(origin -> origin != null && !origin.isBlank())
                .map(origin -> origin.trim().toLowerCase(Locale.ROOT))
                .toList();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!PATH.equals(exchange.getRequest().getPath().value())) {
            return chain.filter(exchange);
        }
        if (!isOriginAllowed(exchange.getRequest().getHeaders().getFirst(HttpHeaders.ORIGIN))) {
            return reject(exchange, HttpStatus.FORBIDDEN, "ORIGIN_NOT_ALLOWED", "WebSocket origin is not allowed");
        }
        String ticket = exchange.getRequest().getQueryParams().getFirst(TICKET_PARAM);
        return Mono.fromCallable(() -> ticketStore.consume(ticket))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ex -> {
                    log.warn("WebSocket ticket lookup failed", ex);
                    return Mono.error(new TicketLookupException());
                })
                // fromCallable 将 null 转为空流，必须在 flatMap 之前处理票据未命中。
                .switchIfEmpty(Mono.error(new InvalidTicketException()))
                .flatMap(payload -> {
                    WsPrincipal principal = new WsPrincipal(payload.username(), payload.roles(), payload.generation());
                    return chain.filter(exchange.mutate().principal(Mono.just(principal)).build());
                })
                .onErrorResume(InvalidTicketException.class,
                        ex -> reject(exchange, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                                "Missing or invalid WebSocket ticket"))
                .onErrorResume(TicketLookupException.class,
                        ex -> reject(exchange, HttpStatus.SERVICE_UNAVAILABLE, "WS_TICKET_UNAVAILABLE",
                                "WebSocket ticket service is unavailable"));
    }

    private boolean isOriginAllowed(String origin) {
        if (allowedOrigins.isEmpty()) {
            // 允许列表缺失时失败关闭，避免部署漏配变成任意来源可连。
            return false;
        }
        if (origin == null || origin.isBlank()) {
            // 非浏览器客户端不发送 Origin；票据仍是一次性且必须携带。
            return true;
        }
        return allowedOrigins.contains(origin.trim().toLowerCase(Locale.ROOT));
    }

    private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(new IllegalStateException("Response already committed"));
        }
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body = ("{\"success\":false,\"errorCode\":\"" + code + "\",\"message\":\"" + message + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }

    private static final class TicketLookupException extends RuntimeException {
    }

    private static final class InvalidTicketException extends RuntimeException {
    }
}
