package com.tutict.finalassignmentcloud.auth.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentcloud.auth.client.AuditLogClient;
import com.tutict.finalassignmentcloud.auth.client.DriverClient;
import com.tutict.finalassignmentcloud.auth.client.RoleClient;
import com.tutict.finalassignmentcloud.auth.client.UserClient;
import com.tutict.finalassignmentcloud.auth.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentcloud.auth.reliability.RegistrationIdempotencyService;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserView;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthWsServiceLogoutTest {

    @Test
    void redisBlacklistFailureDoesNotAbortLogoutAfterRefreshRevocation() {
        TokenProvider tokenProvider = mock(TokenProvider.class);
        UserClient userClient = mock(UserClient.class);
        RefreshTokenService refreshTokenService = mock(RefreshTokenService.class);
        TokenBlacklistService tokenBlacklistService = mock(TokenBlacklistService.class);
        InternalUserView view = new InternalUserView();
        view.setUserId(1L);
        view.setUsername("alice");
        view.setStatus("Active");
        when(userClient.getAuthenticationView("alice")).thenReturn(view);
        when(tokenProvider.getExpirationMs("jwt")).thenReturn(60_000L);
        doThrow(new RuntimeException("redis down")).when(tokenBlacklistService).blacklist("jwt", 60_000L);
        AuthWsService service = new AuthWsService(tokenProvider, mock(AuditLogClient.class), userClient,
                mock(RoleClient.class), mock(DriverClient.class), mock(PasswordEncoder.class),
                refreshTokenService, tokenBlacklistService, mock(RegistrationIdempotencyService.class));

        assertDoesNotThrow(() -> service.logout("alice", "Bearer jwt"));

        verify(refreshTokenService).revokeUserTokens(1L);
        verify(tokenBlacklistService).blacklist("jwt", 60_000L);
    }
}
