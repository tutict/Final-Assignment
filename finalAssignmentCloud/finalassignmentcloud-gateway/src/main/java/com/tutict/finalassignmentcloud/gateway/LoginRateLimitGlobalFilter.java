package com.tutict.finalassignmentcloud.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Component
public class LoginRateLimitGlobalFilter implements GlobalFilter, Ordered {

    static final int MAX_ACCOUNT_PER_MINUTE = 8;
    static final int MAX_IP_PER_MINUTE = 40;
    static final long LOCK_MILLIS = 120_000L;
    static final long WINDOW_MILLIS = 60_000L;
    static final int MAX_BUCKETS = 4_096;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Window> accounts = new ConcurrentHashMap<>();
    private final Map<String, Window> ips = new ConcurrentHashMap<>();

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        if (!HttpMethod.POST.equals(exchange.getRequest().getMethod()) || !"/api/auth/login".equals(path)) {
            return chain.filter(exchange);
        }
        return DataBufferUtils.join(exchange.getRequest().getBody())
                .defaultIfEmpty(exchange.getResponse().bufferFactory().wrap(new byte[0]))
                .flatMap(buffer -> {
                    byte[] bytes = new byte[buffer.readableByteCount()];
                    buffer.read(bytes);
                    DataBufferUtils.release(buffer);
                    String username = username(bytes);
                    String ip = remoteIp(exchange);
                    long retry = reserve(username, ip);
                    if (retry > 0) {
                        return reject(exchange, retry);
                    }
                    ServerHttpRequest decorated = new ServerHttpRequestDecorator(exchange.getRequest()) {
                        @Override
                        public Flux<DataBuffer> getBody() {
                            return Flux.just(exchange.getResponse().bufferFactory().wrap(bytes));
                        }
                    };
                    return chain.filter(exchange.mutate().request(decorated).build());
                });
    }

    long reserve(String username, String ip) {
        long now = Instant.now().toEpochMilli();
        String accountKey = null;
        long retry = 0L;
        if (username != null && !username.isBlank()) {
            accountKey = "account:" + username;
            retry = reserve(accounts, accountKey, MAX_ACCOUNT_PER_MINUTE, now);
        }
        String ipKey = "ip:" + ip;
        if (retry <= 0L) {
            retry = reserve(ips, ipKey, MAX_IP_PER_MINUTE, now);
        }
        trimBuckets(now, accountKey, ipKey);
        return retry;
    }

    private long reserve(Map<String, Window> buckets, String key, int limit, long now) {
        Window window = buckets.computeIfAbsent(key, ignored -> new Window());
        synchronized (window) {
            window.lastTouched = now;
            if (window.lockedUntil > now) {
                return Math.max(1L, (long) Math.ceil((window.lockedUntil - now) / 1000.0));
            }
            window.evictExpiredStamps(now);
            if (window.stamps.size() >= limit) {
                window.lockedUntil = now + LOCK_MILLIS;
                window.stamps.clear();
                return LOCK_MILLIS / 1000L;
            }
            window.stamps.addLast(now);
            return 0L;
        }
    }

    /**
     * 随机用户名会在 accounts 里留下永久桶；超过软阈值时先清掉窗口与锁定都已过期的桶，
     * 仍超限则按最近触达时间淘汰最旧的桶，保证内存有界。
     */
    private void trimBuckets(long now, String accountKey, String ipKey) {
        if (accounts.size() + ips.size() <= MAX_BUCKETS) {
            return;
        }
        sweepStale(accounts, now);
        sweepStale(ips, now);
        int excess = accounts.size() + ips.size() - MAX_BUCKETS;
        if (excess <= 0) {
            return;
        }
        List<Map.Entry<String, Window>> entries = new ArrayList<>(accounts.size() + ips.size());
        entries.addAll(accounts.entrySet());
        entries.addAll(ips.entrySet());
        entries.sort(Comparator.comparingLong(entry -> entry.getValue().lastTouched));
        for (Map.Entry<String, Window> entry : entries) {
            if (excess <= 0) {
                break;
            }
            String key = entry.getKey();
            if (key.equals(accountKey) || key.equals(ipKey)) {
                continue;
            }
            if (accounts.remove(key, entry.getValue())) {
                excess--;
            } else if (ips.remove(key, entry.getValue())) {
                excess--;
            }
        }
    }

    private void sweepStale(Map<String, Window> buckets, long now) {
        buckets.entrySet().removeIf(entry -> {
            Window window = entry.getValue();
            synchronized (window) {
                return window.isStale(now);
            }
        });
    }

    private Mono<Void> reject(ServerWebExchange exchange, long retryAfter) {
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body = ("{\"success\":false,\"errorCode\":\"LOGIN_RATE_LIMITED\",\"retryAfterSeconds\":" + retryAfter + "}")
                .getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    private static String username(byte[] body) {
        try {
            JsonNode node = JSON.readTree(body);
            String username = node.path("username").asText("");
            return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        } catch (Exception ex) {
            return "";
        }
    }

    private static String remoteIp(ServerWebExchange exchange) {
        if (exchange.getRequest().getRemoteAddress() == null
                || exchange.getRequest().getRemoteAddress().getAddress() == null) {
            return "unknown";
        }
        return exchange.getRequest().getRemoteAddress().getAddress().getHostAddress();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    private static final class Window {
        private final Deque<Long> stamps = new ArrayDeque<>();
        private long lockedUntil;
        private long lastTouched;

        private void evictExpiredStamps(long now) {
            while (!stamps.isEmpty() && now - stamps.peekFirst() > WINDOW_MILLIS) {
                stamps.removeFirst();
            }
        }

        private boolean isStale(long now) {
            if (lockedUntil > now) {
                return false;
            }
            evictExpiredStamps(now);
            return stamps.isEmpty();
        }
    }
}