package com.tutict.finalassignmentcloud.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.tutict.finalassignmentcloud.auth.reliability.BlacklistAccessPolicy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Service
public class TokenBlacklistService {

    private static final Logger LOG = LoggerFactory.getLogger(TokenBlacklistService.class);
    private static final String BLACKLIST_PREFIX = "blacklist:";
    private static final int MAX_LOCAL_REVOCATIONS = 4_096;
    private static final long LOCAL_CACHE_MAX_TTL_MILLIS = TimeUnit.MINUTES.toMillis(30);

    private final RedisTemplate<String, Object> redisTemplate;
    private final boolean failOpenWhenUnavailable;
    private final ConcurrentHashMap<String, Long> localRevocations = new ConcurrentHashMap<>();

    public TokenBlacklistService(
            RedisTemplate<String, Object> redisTemplate,
            @Value("${app.security.token-blacklist.fail-open:false}") boolean failOpenWhenUnavailable) {
        this.redisTemplate = redisTemplate;
        this.failOpenWhenUnavailable = failOpenWhenUnavailable;
    }

    public void blacklist(String token, long ttlMillis) {
        if (!StringUtils.hasText(token) || ttlMillis <= 0) {
            return;
        }
        remember(token, ttlMillis);
        try {
            redisTemplate.opsForValue().set(key(token), "revoked", ttlMillis, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ex) {
            if (failOpenWhenUnavailable) {
                LOG.warn("Failed to blacklist access token because Redis is unavailable", ex);
                return;
            }
            throw ex;
        }
    }

    public BlacklistAccessPolicy.Verdict inspect(String token) {
        if (!StringUtils.hasText(token)) {
            return BlacklistAccessPolicy.Verdict.CLEAR;
        }
        if (locallyRevoked(token)) {
            return BlacklistAccessPolicy.Verdict.REVOKED;
        }
        try {
            Long remainingMillis = redisTemplate.getExpire(key(token), TimeUnit.MILLISECONDS);
            if (remainingMillis == null || remainingMillis == -2L) {
                return BlacklistAccessPolicy.Verdict.CLEAR;
            }
            if (remainingMillis == -1L) {
                remember(token, LOCAL_CACHE_MAX_TTL_MILLIS);
                return BlacklistAccessPolicy.Verdict.REVOKED;
            }
            if (remainingMillis > 0) {
                // 本地缓存只保留 Redis 剩余寿命（封顶 30 分钟），避免检查动作把缓存寿命
                // 反复续到 30 分钟、比 token 本身活得更久。
                remember(token, Math.min(remainingMillis, LOCAL_CACHE_MAX_TTL_MILLIS));
                return BlacklistAccessPolicy.Verdict.REVOKED;
            }
            return BlacklistAccessPolicy.Verdict.CLEAR;
        } catch (RuntimeException ex) {
            LOG.error("Failed to check access token blacklist", ex);
            return locallyRevoked(token)
                    ? BlacklistAccessPolicy.Verdict.REVOKED
                    : BlacklistAccessPolicy.Verdict.UNAVAILABLE;
        }
    }

    public boolean isBlacklisted(String token) {
        return inspect(token) == BlacklistAccessPolicy.Verdict.REVOKED;
    }

    private void remember(String token, long ttlMillis) {
        String digest = sha256(token);
        localRevocations.put(digest, System.currentTimeMillis() + Math.max(ttlMillis, 1));
        if (localRevocations.size() > MAX_LOCAL_REVOCATIONS) {
            trimLocalRevocations(digest);
        }
    }

    /**
     * 本地撤销缓存有界：先清已过期项，仍超限时淘汰最早到期（对后续校验价值最低）的条目，
     * 直到回落到 75% 低水位，避免每次新增都触发整理。
     */
    private void trimLocalRevocations(String keepDigest) {
        synchronized (localRevocations) {
            if (localRevocations.size() <= MAX_LOCAL_REVOCATIONS) {
                return;
            }
            long now = System.currentTimeMillis();
            localRevocations.entrySet().removeIf(entry -> entry.getValue() == null || entry.getValue() <= now);
            int target = Math.max(1, MAX_LOCAL_REVOCATIONS * 3 / 4);
            int excess = localRevocations.size() - target;
            if (excess <= 0) {
                return;
            }
            List<Map.Entry<String, Long>> candidates = new ArrayList<>();
            for (Map.Entry<String, Long> entry : localRevocations.entrySet()) {
                if (!entry.getKey().equals(keepDigest)) {
                    candidates.add(entry);
                }
            }
            candidates.sort(Comparator.comparingLong(Map.Entry::getValue));
            int removed = 0;
            for (Map.Entry<String, Long> entry : candidates) {
                if (removed >= excess) {
                    break;
                }
                if (localRevocations.remove(entry.getKey(), entry.getValue())) {
                    removed++;
                }
            }
        }
    }

    private boolean locallyRevoked(String token) {
        Long until = localRevocations.get(sha256(token));
        if (until == null) {
            return false;
        }
        if (until < System.currentTimeMillis()) {
            localRevocations.remove(sha256(token));
            return false;
        }
        return true;
    }

    public boolean reachable() {
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            return pong != null && pong.equalsIgnoreCase("PONG");
        } catch (RuntimeException ex) {
            LOG.warn("Redis ping failed: {}", ex.toString());
            return false;
        }
    }

    private String key(String token) {
        return BLACKLIST_PREFIX + sha256(token);
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm is unavailable", ex);
        }
    }
}
