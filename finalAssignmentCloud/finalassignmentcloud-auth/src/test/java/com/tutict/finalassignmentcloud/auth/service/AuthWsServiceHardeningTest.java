package com.tutict.finalassignmentcloud.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentcloud.auth.client.AuditLogClient;
import com.tutict.finalassignmentcloud.auth.client.DriverClient;
import com.tutict.finalassignmentcloud.auth.client.RoleClient;
import com.tutict.finalassignmentcloud.auth.client.UserClient;
import com.tutict.finalassignmentcloud.auth.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentcloud.auth.reliability.RegistrationIdempotencyService;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserView;
import com.tutict.finalassignmentcloud.dto.request.RefreshRequest;
import com.tutict.finalassignmentcloud.dto.response.TokenResponse;
import com.tutict.finalassignmentcloud.entity.AuditLoginLog;
import com.tutict.finalassignmentcloud.entity.SysRole;
import com.tutict.finalassignmentcloud.entity.SysUserRole;
import com.tutict.finalassignmentcloud.exception.DependencyUnavailableException;
import feign.FeignException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthWsServiceHardeningTest {

    private TokenProvider tokenProvider;
    private AuditLogClient auditLogClient;
    private UserClient userClient;
    private RoleClient roleClient;
    private PasswordEncoder passwordEncoder;
    private RefreshTokenService refreshTokenService;
    private TokenBlacklistService tokenBlacklistService;
    private AuthWsService service;

    @BeforeEach
    void setUp() {
        tokenProvider = mock(TokenProvider.class);
        auditLogClient = mock(AuditLogClient.class);
        userClient = mock(UserClient.class);
        roleClient = mock(RoleClient.class);
        passwordEncoder = mock(PasswordEncoder.class);
        refreshTokenService = mock(RefreshTokenService.class);
        tokenBlacklistService = mock(TokenBlacklistService.class);
        service = new AuthWsService(tokenProvider, auditLogClient, userClient, roleClient,
                mock(DriverClient.class), passwordEncoder, refreshTokenService, tokenBlacklistService,
                mock(RegistrationIdempotencyService.class));
    }

    @Test
    void inactiveUserCannotLogin() {
        when(userClient.getAuthenticationView("alice")).thenReturn(view(1L, "alice", "Locked"));
        when(passwordEncoder.matches("secret", "hash")).thenReturn(true);

        assertThrows(BadCredentialsException.class, () -> service.login(login("alice", "secret")));

        ArgumentCaptor<AuditLoginLog> captor = ArgumentCaptor.forClass(AuditLoginLog.class);
        verify(auditLogClient).createLoginLog(captor.capture());
        assertEquals("ACCOUNT_INACTIVE", captor.getValue().getFailureReason());
        verify(refreshTokenService, never()).createRefreshToken(any());
    }

    @Test
    void activeUserCanStillLogin() {
        when(userClient.getAuthenticationView("alice")).thenReturn(view(1L, "alice", "Active"));
        when(passwordEncoder.matches("secret", "hash")).thenReturn(true);
        stubRoles(1L, "ADMIN", "Admin", "System", "All");
        when(tokenProvider.validateRoleClaims(anyString(), anyString(), anyString())).thenReturn(true);
        when(tokenProvider.createEnhancedToken("alice", "ADMIN", "System", "All")).thenReturn("jwt");
        when(refreshTokenService.createRefreshToken(1L)).thenReturn("refresh");

        Map<String, Object> result = service.login(login("alice", "secret"));

        assertEquals("jwt", result.get("jwtToken"));
        assertEquals("refresh", result.get("refreshToken"));
    }

    @Test
    void inactiveUserCannotRefresh() {
        InternalUserProfile profile = new InternalUserProfile();
        profile.setUserId(1L);
        profile.setUsername("alice");
        profile.setStatus("Inactive");
        when(refreshTokenService.validateRefreshToken("raw")).thenReturn(1L);
        when(userClient.getById(1L)).thenReturn(profile);
        stubRoles(1L, "ADMIN", "Admin", "System", "All");

        assertThrows(BadCredentialsException.class, () -> service.refresh(refresh("raw")));

        verify(refreshTokenService, never()).rotateRefreshToken(any(), anyString());
    }

    @Test
    void blankCredentialsAreRejectedAsIllegalArgument() {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername("   ");
        request.setPassword("secret");

        assertThrows(IllegalArgumentException.class, () -> service.login(request));
    }

    @Test
    void loginRethrowsDependencyUnavailableFromRoleLookup() {
        when(userClient.getAuthenticationView("alice")).thenReturn(view(1L, "alice", "Active"));
        when(passwordEncoder.matches("secret", "hash")).thenReturn(true);
        FeignException unavailable = mock(FeignException.class);
        when(unavailable.status()).thenReturn(503);
        when(userClient.listUserRoles(1L)).thenThrow(unavailable);

        assertThrows(DependencyUnavailableException.class, () -> service.login(login("alice", "secret")));
    }

    @Test
    void refreshRethrowsDependencyUnavailableFromRoleLookup() {
        InternalUserProfile profile = new InternalUserProfile();
        profile.setUserId(1L);
        profile.setUsername("alice");
        profile.setStatus("Active");
        when(refreshTokenService.validateRefreshToken("raw")).thenReturn(1L);
        when(userClient.getById(1L)).thenReturn(profile);
        FeignException unavailable = mock(FeignException.class);
        when(unavailable.status()).thenReturn(503);
        when(userClient.listUserRoles(1L)).thenThrow(unavailable);

        assertThrows(DependencyUnavailableException.class, () -> service.refresh(refresh("raw")));
    }

    @Test
    void tenantLookupDependencyFailureAlsoPropagatesOnLogin() {
        FeignException unavailable = mock(FeignException.class);
        when(unavailable.status()).thenReturn(503);
        when(userClient.getAuthenticationView("alice")).thenThrow(unavailable);

        DependencyUnavailableException error = assertThrows(DependencyUnavailableException.class,
                () -> service.login(login("alice", "secret")));
        assertNotNull(error.getMessage());
    }

    private void stubRoles(Long userId, String code, String name, String type, String scope) {
        SysUserRole relation = new SysUserRole();
        relation.setUserId(userId);
        relation.setRoleId(2);
        when(userClient.listUserRoles(userId)).thenReturn(List.of(relation));
        SysRole role = new SysRole();
        role.setRoleId(2);
        role.setRoleCode(code);
        role.setRoleName(name);
        role.setRoleType(type);
        role.setDataScope(scope);
        when(roleClient.getById(2L)).thenReturn(role);
    }

    private static InternalUserView view(Long userId, String username, String status) {
        InternalUserView view = new InternalUserView();
        view.setUserId(userId);
        view.setUsername(username);
        view.setPassword("hash");
        view.setStatus(status);
        return view;
    }

    private static AuthWsService.LoginRequest login(String username, String password) {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername(username);
        request.setPassword(password);
        return request;
    }

    private static RefreshRequest refresh(String token) {
        RefreshRequest request = new RefreshRequest();
        request.setRefreshToken(token);
        return request;
    }
}
