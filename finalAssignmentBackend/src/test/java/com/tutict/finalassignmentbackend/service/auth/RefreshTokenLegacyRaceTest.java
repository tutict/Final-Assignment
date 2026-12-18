package com.tutict.finalassignmentbackend.service.auth;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.tutict.finalassignmentbackend.entity.auth.RefreshToken;
import com.tutict.finalassignmentbackend.mapper.auth.RefreshTokenMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.BadCredentialsException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RefreshTokenLegacyRaceTest {
    @Test
    void concurrentRevocationWinsOverLegacyDigestBackfill() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        RefreshToken stale = legacy();
        when(mapper.selectList(any())).thenReturn(List.of(stale));
        when(crypto.decrypt("encrypted")).thenReturn("raw");
        when(crypto.constantTimeEquals("raw", "raw")).thenReturn(true);
        when(mapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(0);

        assertThatThrownBy(() -> new RefreshTokenService(mapper, crypto, 3600).validateRefreshToken("raw"))
                .isInstanceOf(BadCredentialsException.class);
        verify(mapper, never()).updateById(any(RefreshToken.class));
    }

    @Test
    void activeLegacyTokenBackfillsOnlyDigestWithRevocationPredicate() {
        RefreshTokenMapper mapper = mock(RefreshTokenMapper.class);
        PqcTokenCrypto crypto = mock(PqcTokenCrypto.class);
        when(mapper.selectList(any())).thenReturn(List.of(legacy()));
        when(crypto.decrypt("encrypted")).thenReturn("raw");
        when(crypto.constantTimeEquals("raw", "raw")).thenReturn(true);
        when(mapper.update(isNull(), any(UpdateWrapper.class))).thenReturn(1);

        assertThat(new RefreshTokenService(mapper, crypto, 3600).validateRefreshToken("raw")).isEqualTo(42L);
        ArgumentCaptor<UpdateWrapper<RefreshToken>> update = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(mapper).update(isNull(), update.capture());
        assertThat(update.getValue().getSqlSet()).contains("lookup_digest").doesNotContain("revoked", "expires_at", "user_id");
        assertThat(update.getValue().getSqlSegment()).contains("revoked", "expires_at", "lookup_digest IS NULL");
    }

    private RefreshToken legacy() {
        RefreshToken token = new RefreshToken();
        token.setId(7L);
        token.setUserId(42L);
        token.setToken("encrypted");
        token.setRevoked(false);
        token.setExpiresAt(LocalDateTime.now().plusHours(1));
        return token;
    }
}
