package com.tutict.finalassignmentcloud.auth.service;

import com.tutict.finalassignmentcloud.auth.reliability.BlacklistAccessPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TokenBlacklistServiceTest {

    @SuppressWarnings("unchecked")
    private static RedisTemplate<String, Object> redisTemplate() {
        return mock(RedisTemplate.class);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> localRevocations(TokenBlacklistService service) throws Exception {
        Field field = TokenBlacklistService.class.getDeclaredField("localRevocations");
        field.setAccessible(true);
        return (Map<String, Long>) field.get(service);
    }

    @Test
    void localRevocationsStayBoundedUnderManyLogouts() throws Exception {
        RedisTemplate<String, Object> redis = redisTemplate();
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        TokenBlacklistService service = new TokenBlacklistService(redis, true);

        for (int i = 0; i < 6_000; i++) {
            service.blacklist("logout-token-" + i, 60_000L);
        }

        Map<String, Long> local = localRevocations(service);
        assertTrue(local.size() <= 4_096, "local revocation cache must be bounded, was " + local.size());
        assertFalse(local.isEmpty());
    }

    @Test
    void inspectCachesRedisRevocationOnlyForRemainingTokenTtl() throws Exception {
        RedisTemplate<String, Object> redis = redisTemplate();
        when(redis.getExpire(anyString(), eq(TimeUnit.MILLISECONDS))).thenReturn(2_000L);
        TokenBlacklistService service = new TokenBlacklistService(redis, false);
        long before = System.currentTimeMillis();

        assertEquals(BlacklistAccessPolicy.Verdict.REVOKED, service.inspect("revoked-token"));

        Map<String, Long> local = localRevocations(service);
        assertEquals(1, local.size());
        String digest = local.keySet().iterator().next();
        long expiry = local.get(digest);
        assertTrue(expiry <= before + 2_000L + 500L, "local expiry must not exceed remaining token TTL");
        assertTrue(expiry >= before, "local entry must be remembered");

        // 本地缓存过期后再次检查 Redis，应按新的剩余 TTL 重新缓存，而不是续到 30 分钟。
        local.put(digest, System.currentTimeMillis() - 1);
        when(redis.getExpire(anyString(), eq(TimeUnit.MILLISECONDS))).thenReturn(500L);
        long second = System.currentTimeMillis();
        assertEquals(BlacklistAccessPolicy.Verdict.REVOKED, service.inspect("revoked-token"));
        expiry = local.get(digest);
        assertTrue(expiry <= second + 500L + 500L, "re-inspection must follow the shrinking remaining TTL");
    }

    @Test
    void inspectReturnsClearWhenRedisKeyMissing() {
        RedisTemplate<String, Object> redis = redisTemplate();
        when(redis.getExpire(anyString(), eq(TimeUnit.MILLISECONDS))).thenReturn(-2L);
        TokenBlacklistService service = new TokenBlacklistService(redis, false);

        assertEquals(BlacklistAccessPolicy.Verdict.CLEAR, service.inspect("active-token"));
    }

    @Test
    void redisFailureStillReturnsUnavailableUnlessLocallyRevoked() {
        RedisTemplate<String, Object> redis = redisTemplate();
        ValueOperations<String, Object> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        doThrow(new RuntimeException("redis down")).when(valueOps)
                .set(anyString(), any(), anyLong(), any(TimeUnit.class));
        when(redis.getExpire(anyString(), eq(TimeUnit.MILLISECONDS)))
                .thenThrow(new RuntimeException("redis down"));
        TokenBlacklistService service = new TokenBlacklistService(redis, true);

        assertEquals(BlacklistAccessPolicy.Verdict.UNAVAILABLE, service.inspect("unknown-token"));
        service.blacklist("locally-revoked", 60_000L);
        assertEquals(BlacklistAccessPolicy.Verdict.REVOKED, service.inspect("locally-revoked"));
    }
}
