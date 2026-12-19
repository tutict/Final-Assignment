package com.tutict.finalassignmentcloud.auth.service;

import com.tutict.finalassignmentcloud.auth.entity.auth.RefreshToken;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentcloud.auth.mapper.auth.RefreshTokenMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefreshTokenServiceHardeningTest {

    @Test
    void legacyLookupScansPastFirstHundredRows() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        String raw = "legacy-refresh-token";

        List<RefreshToken> pageOne = new ArrayList<>();
        for (long id = 1; id <= 200; id++) {
            pageOne.add(legacyToken(id, "enc-other-" + id));
        }
        RefreshToken match = legacyToken(201L, "enc-match");

        when(mapper.selectList(any())).thenReturn(pageOne, List.of(match));
        when(mapper.update(any(), any())).thenReturn(1);
        when(crypto.decrypt(anyString())).thenReturn("other");
        when(crypto.decrypt("enc-match")).thenReturn(raw);
        when(crypto.constantTimeEquals(eq(raw), anyString()))
                .thenAnswer(invocation -> raw.equals(invocation.getArgument(1)));

        RefreshTokenService service = new RefreshTokenService(mapper, crypto, 3600L);

        Long userId = service.validateRefreshToken(raw);

        assertEquals(9L, userId);
        verify(mapper, times(2)).selectList(any());
        verify(mapper).update(org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    void defaultLookupKeyKeepsLegacyDigestCompatibility() throws Exception {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        when(crypto.encrypt(anyString())).thenReturn("encrypted");

        RefreshTokenService service = new RefreshTokenService(mapper, crypto, 3600L);
        String raw = service.createRefreshToken(9L);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(mapper).insert(captor.capture());
        assertEquals(hmac(raw, "refresh-token-lookup-v1"), captor.getValue().getLookupDigest());
    }

    @Test
    void configuredLookupKeyWritesDigestWithConfiguredKey() throws Exception {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        when(crypto.encrypt(anyString())).thenReturn("encrypted");

        RefreshTokenService service = new RefreshTokenService(mapper, crypto, 3600L, "rotated-lookup-secret");
        String raw = service.createRefreshToken(9L);

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(mapper).insert(captor.capture());
        assertEquals(hmac(raw, "rotated-lookup-secret"), captor.getValue().getLookupDigest());
        assertNotEquals(hmac(raw, "refresh-token-lookup-v1"), captor.getValue().getLookupDigest());
    }

    @Test
    void configuredLookupKeyFallsBackToLegacyDigestAndBackfills() throws Exception {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        String raw = "existing-refresh-token";
        String legacyDigest = hmac(raw, "refresh-token-lookup-v1");
        RefreshToken legacyRow = legacyToken(5L, "enc-legacy");
        legacyRow.setLookupDigest(legacyDigest);
        when(mapper.selectOne(any())).thenReturn(null, legacyRow);
        when(mapper.update(any(), any())).thenReturn(1);
        when(crypto.decrypt("enc-legacy")).thenReturn(raw);
        when(crypto.constantTimeEquals(raw, raw)).thenReturn(true);

        RefreshTokenService service = new RefreshTokenService(mapper, crypto, 3600L, "rotated-lookup-secret");
        Long userId = service.validateRefreshToken(raw);

        assertEquals(9L, userId);
        @SuppressWarnings({"rawtypes", "unchecked"})
        ArgumentCaptor<UpdateWrapper<RefreshToken>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(mapper).update(org.mockito.ArgumentMatchers.isNull(), captor.capture());
        org.junit.jupiter.api.Assertions.assertTrue(captor.getValue().getSqlSet().startsWith("lookup_digest="));
        org.junit.jupiter.api.Assertions.assertFalse(captor.getValue().getSqlSet().contains("revoked"));
        assertEquals(hmac(raw, "rotated-lookup-secret"), legacyRow.getLookupDigest(),
                "legacy-keyed row must be re-indexed with the configured key");
    }

    private static String hmac(String raw, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
    }

    private static RefreshToken legacyToken(long id, String encrypted) {
        RefreshToken token = new RefreshToken();
        token.setId(id);
        token.setToken(encrypted);
        token.setUserId(9L);
        token.setRevoked(false);
        token.setExpiresAt(LocalDateTime.now().plusDays(1));
        return token;
    }
}
