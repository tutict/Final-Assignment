package com.tutict.finalassignmentcloud.gateway.realtime;

import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.WebSocketSession;
import org.springframework.web.reactive.socket.CloseStatus;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 业务事件 WebSocket 端点。
 *
 * 维护「用户名 -> 会话集合」的注册表，把 traffic 服务发布的状态变更事件
 * 推送给对应用户。事件载荷是扁平 JSON，与 Flutter / React 端的解析保持一致。
 */
@Component
public class BusinessWebSocketHandler implements WebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(BusinessWebSocketHandler.class);

    private final Map<String, Set<Session>> sessionsByUsername = new ConcurrentHashMap<>();
    private final WsTicketStore ticketStore;

    public BusinessWebSocketHandler(WsTicketStore ticketStore) {
        this.ticketStore = ticketStore;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        return session.getHandshakeInfo().getPrincipal()
                .ofType(WsPrincipal.class)
                .switchIfEmpty(Mono.error(new IllegalStateException("WebSocket session has no principal")))
                .flatMap(principal -> Mono.fromCallable(() -> authorized(principal.getName(), principal.getGeneration()))
                        .subscribeOn(Schedulers.boundedElastic())
                        .flatMap(allowed -> {
                            if (!allowed) {
                                return session.close(CloseStatus.POLICY_VIOLATION);
                            }
                            Session holder = open(principal.getName(), principal.getGeneration(), session);
                            // 通知可能在第一次校验后、注册前到达；注册后再读一次，封住这个交错窗口。
                            if (!authorized(holder.username, holder.generation)) {
                                invalidate(holder);
                                return Mono.empty();
                            }
                            return session.receive()
                                    .doOnNext(message -> handleInbound(holder, message))
                                    .then()
                                    .doFinally(signal -> close(holder));
                        }));
    }

    public void pushToUser(String username, String payload) {
        if (username == null || username.isBlank()) {
            // 没有明确接收人的事件必须丢弃：广播会把业务状态泄露给所有在线会话。
            log.warn("Dropped business WebSocket event without target user");
            return;
        }
        Set<Session> sessions = sessionsByUsername.get(username);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        // 调用方是 Redis 监听线程；在发送前复核，漏收撤销通知也不能继续收到事件。
        sessions.forEach(session -> {
            if (authorized(session.username, session.generation)) {
                session.send(payload);
            } else {
                invalidate(session);
            }
        });
    }

    public void broadcast(String payload) {
        sessionsByUsername.keySet().forEach(username -> pushToUser(username, payload));
    }

    public void revokeUserSessions(String username) {
        Set<Session> sessions = sessionsByUsername.get(username);
        if (sessions != null) {
            sessions.forEach(session -> {
                if (!authorized(session.username, session.generation)) {
                    invalidate(session);
                }
            });
        }
    }

    private boolean authorized(String username, String generation) {
        try {
            return ticketStore.isGenerationCurrent(username, generation);
        } catch (RuntimeException unavailable) {
            log.warn("WebSocket generation lookup failed for user={}", username, unavailable);
            return false;
        }
    }

    private void invalidate(Session session) {
        if (session.revoked.compareAndSet(false, true)) {
            close(session);
            Mono.defer(() -> session.session.close(CloseStatus.POLICY_VIOLATION))
                    .subscribe(null, error -> log.warn("Failed to close revoked WebSocket for user={}", session.username, error));
        }
    }

    public int activeSessionCount() {
        return sessionsByUsername.values().stream().mapToInt(Set::size).sum();
    }

    private void handleInbound(Session holder, WebSocketMessage message) {
        if (message.getType() == WebSocketMessage.Type.TEXT) {
            // 前端只消费服务端推送的事件，收到客户端消息无需处理。
            log.debug("Ignoring inbound WebSocket message for user={}", holder.username);
        }
    }

    private Session open(String username, String generation, WebSocketSession session) {
        Session holder = new Session(username, generation, session);
        // 注册与注销必须落在同一次 compute 里：否则注销线程可能在"集合已空"与"移除表项"之间
        // 让新会话挂到一个已被摘掉的集合上，导致该会话再也收不到推送。
        sessionsByUsername.compute(username, (key, sessions) -> {
            Set<Session> target = sessions == null ? new CopyOnWriteArraySet<>() : sessions;
            target.add(holder);
            return target;
        });
        // 单一订阅 + concatMap 保证同一会话的帧按序发送，不会交错。
        holder.outboundSubscription = holder.outbound.asFlux()
                .concatMap(message -> session.send(Mono.just(message)))
                .subscribe(null, error -> log.warn("WebSocket send failed for user={}", username, error));
        log.info("WebSocket session registered for user={}, activeSessions={}",
                username, activeSessionCount());
        return holder;
    }

    private void close(Session holder) {
        sessionsByUsername.computeIfPresent(holder.username, (key, sessions) -> {
            sessions.remove(holder);
            return sessions.isEmpty() ? null : sessions;
        });
        if (holder.outboundSubscription != null) {
            holder.outboundSubscription.dispose();
        }
        holder.outbound.tryEmitComplete();
        log.info("WebSocket session closed for user={}, activeSessions={}",
                holder.username, activeSessionCount());
    }

    private static final class Session {

        private final String username;
        private final String generation;
        private final WebSocketSession session;
        private final AtomicBoolean revoked = new AtomicBoolean();
        private Disposable outboundSubscription;
        private final Sinks.Many<WebSocketMessage> outbound =
                Sinks.many().unicast().onBackpressureBuffer();

        private Session(String username, String generation, WebSocketSession session) {
            this.username = username;
            this.generation = generation;
            this.session = session;
        }

        private void send(String payload) {
            if (!session.isOpen()) {
                return;
            }
            Sinks.EmitResult result = outbound.tryEmitNext(session.textMessage(payload));
            if (result.isFailure()) {
                log.warn("Dropped WebSocket event for user={}, reason={}", username, result);
            }
        }
    }
}
