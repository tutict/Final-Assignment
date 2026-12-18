package com.tutict.finalassignmentbackend.service.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.tutict.finalassignmentbackend.reliability.BlacklistAccessPolicy;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TokenBlacklistBoundTest {
    @Test
    void revocationCacheIsBoundedAndEvictionDoesNotAdmitTokensDuringRedisOutage() {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        TokenBlacklistService service = new TokenBlacklistService(redis, false);
        for (int i = 0; i < 20100; i++) service.blacklist("token-" + i, 60000);
        Object entries = ReflectionTestUtils.getField(service, "localRevocations");
        long size;
        if (entries instanceof Cache<?, ?> cache) {
            cache.cleanUp();
            size = cache.estimatedSize();
        } else {
            size = ((Map<?, ?>) entries).size();
        }
        assertThat(size).isLessThanOrEqualTo(20000);
        when(redis.hasKey(anyString())).thenThrow(new IllegalStateException("offline"));
        assertThat(service.inspect("token-20099")).isEqualTo(BlacklistAccessPolicy.Verdict.REVOKED);
        assertThat(service.inspect("uncached-token"))
                .as("lost local revocation knowledge must conservatively deny during outage")
                .isEqualTo(BlacklistAccessPolicy.Verdict.REVOKED);
    }

    @Test
    void rememberingTheSameTokenNeverShortensItsRevocation() throws Exception {
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        TokenBlacklistService service = new TokenBlacklistService(redis, false);
        service.blacklist("same-token", 60000);
        service.blacklist("same-token", 1);
        Thread.sleep(20);
        assertThat(service.inspect("same-token")).isEqualTo(BlacklistAccessPolicy.Verdict.REVOKED);
    }
}
