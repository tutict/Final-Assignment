package finalassignmentbackend.service.auth;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

@ApplicationScoped
public class LoginAttemptLimiter {

    static final int MAX_ACCOUNT_PER_MINUTE = 8;
    static final int MAX_IP_PER_MINUTE = 40;
    static final long LOCK_MILLIS = 120_000L;

    private final Map<String, Window> accounts = new ConcurrentHashMap<>();
    private final Map<String, Window> ips = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final int capacity;
    private long nextAccountSweep;
    private long nextIpSweep;

    public LoginAttemptLimiter() { this(System::currentTimeMillis, 10_000); }
    LoginAttemptLimiter(LongSupplier clock, int capacity) { this.clock = clock; this.capacity = capacity; }

    public long reserve(String username, String remoteIp) {
        long ipRetry = reserveIp(remoteIp);
        return ipRetry > 0 ? ipRetry : reserveAccount(username);
    }

    public long reserveAccount(String username) {
        String normalized = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        return normalized.isBlank() ? 0 : reserve(accounts, "account:" + digest(normalized), MAX_ACCOUNT_PER_MINUTE);
    }

    public long reserveIp(String remoteIp) {
        String ip = remoteIp == null || remoteIp.isBlank() ? "unknown" : remoteIp.trim();
        return reserve(ips, "ip:" + digest(ip), MAX_IP_PER_MINUTE);
    }

    private long reserve(Map<String, Window> buckets, String key, int limit) {
        long now = clock.getAsLong();
        // Only bookkeeping is locked, never the login handler.
        synchronized (buckets) {
            Window window = buckets.get(key);
            if (window == null) {
                long nextSweep = buckets == accounts ? nextAccountSweep : nextIpSweep;
                if (buckets.size() >= capacity || now >= nextSweep) {
                    buckets.entrySet().removeIf(entry -> entry.getValue().lockedUntil <= now && now - entry.getValue().lastTouched > 180_000L);
                    if (buckets == accounts) nextAccountSweep = now + 1000L; else nextIpSweep = now + 1000L;
                }
                if (buckets.size() >= capacity) return LOCK_MILLIS / 1000L;
                window = new Window(); buckets.put(key, window);
            }
            window.lastTouched = now;
            if (window.lockedUntil > now) {
                return Math.max(1L, (long) Math.ceil((window.lockedUntil - now) / 1000.0));
            }
            while (!window.stamps.isEmpty() && now - window.stamps.peekFirst() > 60_000L) {
                window.stamps.removeFirst();
            }
            if (window.stamps.size() >= limit) {
                window.lockedUntil = now + LOCK_MILLIS;
                window.stamps.clear();
                return LOCK_MILLIS / 1000L;
            }
            window.stamps.addLast(now);
            return 0L;
        }
    }

    private static final class Window {
        private final Deque<Long> stamps = new ArrayDeque<>();
        private long lockedUntil;
        private long lastTouched;
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }
}
