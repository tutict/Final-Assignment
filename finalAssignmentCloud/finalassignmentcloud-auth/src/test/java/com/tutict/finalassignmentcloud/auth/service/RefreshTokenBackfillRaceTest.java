package com.tutict.finalassignmentcloud.auth.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentcloud.auth.entity.auth.RefreshToken;
import com.tutict.finalassignmentcloud.auth.mapper.auth.RefreshTokenMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.BadCredentialsException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RefreshTokenBackfillRaceTest {
    @Test
    void keyRotationBackfillCannotUndoConcurrentRevocation() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = matchingCrypto();
        RefreshToken stale = token("old-digest");
        when(mapper.selectOne(any())).thenReturn(null, stale);
        AtomicBoolean databaseRevoked = new AtomicBoolean(true);
        when(mapper.updateById(any(RefreshToken.class))).thenAnswer(call -> {
            databaseRevoked.set(call.getArgument(0, RefreshToken.class).isRevoked());
            return 1;
        });
        when(mapper.update(any(), any())).thenReturn(0);
        RefreshTokenService service = new RefreshTokenService(mapper, crypto, 3600, "new-key");

        assertThrows(BadCredentialsException.class, () -> service.validateRefreshToken("raw"));
        assertTrue(databaseRevoked.get(), "stale backfill must not restore revoked=false");
        verify(mapper, never()).updateById(any(RefreshToken.class));
    }

    @Test
    void legacyNullDigestBackfillCannotUndoConcurrentRevocation() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = matchingCrypto();
        when(mapper.selectList(any())).thenReturn(List.of(token(null)));
        when(mapper.update(any(), any())).thenReturn(0);

        assertThrows(BadCredentialsException.class, () ->
                new RefreshTokenService(mapper, crypto, 3600).validateRefreshToken("raw"));
        verify(mapper, never()).updateById(any(RefreshToken.class));
    }

    @Test
    void corruptCiphertextDoesNotTriggerDigestWrite() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        when(mapper.selectOne(any())).thenReturn(null, token("old-digest"));
        when(crypto.decrypt("encrypted")).thenThrow(new IllegalStateException("corrupt envelope"));

        assertThrows(BadCredentialsException.class, () -> new RefreshTokenService(mapper, crypto, 3600, "new-key")
                .validateRefreshToken("raw"));
        verify(mapper, never()).updateById(any(RefreshToken.class));
        verify(mapper, never()).update(any(), any());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void successfulBackfillUpdatesOnlyDigestAndChecksActiveOldRow() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = matchingCrypto();
        when(mapper.selectOne(any())).thenReturn(null, token("old-digest"));
        when(mapper.update(any(), any())).thenReturn(1);

        assertEquals(9L, new RefreshTokenService(mapper, crypto, 3600, "new-key").validateRefreshToken("raw"));
        ArgumentCaptor<UpdateWrapper<RefreshToken>> captor = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        UpdateWrapper<RefreshToken> update = captor.getValue();
        assertTrue(update.getSqlSet().startsWith("lookup_digest="));
        assertFalse(update.getSqlSet().contains("revoked"));
        assertTrue(update.getSqlSegment().contains("revoked"));
        assertTrue(update.getSqlSegment().contains("expires_at"));
        assertTrue(update.getSqlSegment().contains("lookup_digest"));
        assertTrue(update.getParamNameValuePairs().containsValue("old-digest"));
        verify(mapper, never()).updateById(any(RefreshToken.class));
    }

    private static PqcTokenCrypto matchingCrypto() {
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        when(crypto.decrypt("encrypted")).thenReturn("raw");
        when(crypto.constantTimeEquals("raw", "raw")).thenReturn(true);
        return crypto;
    }

    private static RefreshToken token(String digest) {
        RefreshToken token = new RefreshToken();
        token.setId(1L);
        token.setUserId(9L);
        token.setToken("encrypted");
        token.setLookupDigest(digest);
        token.setRevoked(false);
        token.setExpiresAt(LocalDateTime.now().plusHours(1));
        return token;
    }
}
