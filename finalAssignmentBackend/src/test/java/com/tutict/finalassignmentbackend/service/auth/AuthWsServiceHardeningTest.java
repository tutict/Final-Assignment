package com.tutict.finalassignmentbackend.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentbackend.config.NetWorkHandler;
import com.tutict.finalassignmentbackend.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentbackend.config.websocket.WsTicketService;
import com.tutict.finalassignmentbackend.dto.request.RefreshRequest;
import com.tutict.finalassignmentbackend.entity.admin.SysRole;
import com.tutict.finalassignmentbackend.entity.admin.SysUser;
import com.tutict.finalassignmentbackend.entity.admin.SysUserRole;
import com.tutict.finalassignmentbackend.entity.audit.AuditLoginLog;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.service.admin.SysRoleService;
import com.tutict.finalassignmentbackend.service.admin.SysUserRoleService;
import com.tutict.finalassignmentbackend.service.admin.SysUserService;
import com.tutict.finalassignmentbackend.service.audit.AuditLoginLogService;
import com.tutict.finalassignmentbackend.service.driver.DriverInformationService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthWsServiceHardeningTest {

    private TokenProvider tokenProvider;
    private AuditLoginLogService auditLoginLogService;
    private SysUserService sysUserService;
    private SysRoleService sysRoleService;
    private SysUserRoleService sysUserRoleService;
    private PasswordEncoder passwordEncoder;
    private RefreshTokenService refreshTokenService;
    private DriverInformationService driverInformationService;
    private AuthWsService service;

    @BeforeEach
    void setUp() {
        tokenProvider = mock(TokenProvider.class);
        auditLoginLogService = mock(AuditLoginLogService.class);
        sysUserService = mock(SysUserService.class);
        sysRoleService = mock(SysRoleService.class);
        sysUserRoleService = mock(SysUserRoleService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        refreshTokenService = mock(RefreshTokenService.class);
        driverInformationService = mock(DriverInformationService.class);
        service = new AuthWsService(
                tokenProvider,
                auditLoginLogService,
                sysUserService,
                sysRoleService,
                sysUserRoleService,
                mock(SysRequestHistoryMapper.class),
                passwordEncoder,
                refreshTokenService,
                mock(TokenBlacklistService.class),
                driverInformationService,
                mock(WsTicketService.class),
                mock(NetWorkHandler.class)
        );
    }

    @Test
    void activeUserLoginStillSucceeds() {
        stubLoginFor(user("Active"));
        stubSingleRole();

        Map<String, Object> result = service.login(loginRequest());

        assertThat(result.get("accessToken")).isEqualTo("access-token");
        assertThat(result.get("refreshToken")).isEqualTo("refresh-token");
    }

    @Test
    void inactiveUserCannotLoginAndReceivesNoTokens() {
        stubLoginFor(user("Inactive"));
        stubSingleRole();

        assertThatThrownBy(() -> service.login(loginRequest()))
                .isInstanceOf(BadCredentialsException.class);

        verify(refreshTokenService, never()).createRefreshToken(anyLong());
        verify(tokenProvider, never()).createToken(anyString(), anyString());
        ArgumentCaptor<AuditLoginLog> log = ArgumentCaptor.forClass(AuditLoginLog.class);
        verify(auditLoginLogService).createAuditLoginLog(log.capture());
        assertThat(log.getValue().getFailureReason()).isEqualTo("ACCOUNT_INACTIVE");
    }

    @Test
    void inactiveUserCannotRefreshTokens() {
        SysUser user = user("Inactive");
        RefreshRequest request = new RefreshRequest();
        request.setRefreshToken("raw-refresh-token");
        when(refreshTokenService.validateRefreshToken("raw-refresh-token")).thenReturn(1L);
        when(sysUserService.findById(1L)).thenReturn(user);

        assertThatThrownBy(() -> service.refresh(request))
                .isInstanceOf(BadCredentialsException.class);

        verify(refreshTokenService, never()).rotateRefreshToken(anyLong(), anyString());
        verify(tokenProvider, never()).createToken(anyString(), anyString());
    }

    @Test
    void roleDataAccessFailurePropagatesInsteadOfBecomingAnEmptyRoleSet() {
        stubLoginFor(user("Active"));
        when(sysUserRoleService.findByUserId(1L, 1, 100))
                .thenThrow(new DataAccessResourceFailureException("role database down"));

        assertThatThrownBy(() -> service.login(loginRequest()))
                .isInstanceOf(DataAccessException.class);
    }

    private void stubLoginFor(SysUser user) {
        when(sysUserService.findByUsername("alice")).thenReturn(user);
        when(passwordEncoder.matches("Secret1!", "hash")).thenReturn(true);
        when(tokenProvider.createToken(anyString(), anyString())).thenReturn("access-token");
        when(tokenProvider.getAccessTokenExpirationSeconds()).thenReturn(3600L);
        when(refreshTokenService.createRefreshToken(anyLong())).thenReturn("refresh-token");
        when(refreshTokenService.getRefreshTokenExpirationSeconds()).thenReturn(604800L);
        when(driverInformationService.findOrCreateLinkedDriver(any())).thenReturn(null);
    }

    private void stubSingleRole() {
        SysUserRole relation = new SysUserRole();
        relation.setUserId(1L);
        relation.setRoleId(2);
        when(sysUserRoleService.findByUserId(1L, 1, 100)).thenReturn(List.of(relation));
        SysRole role = new SysRole();
        role.setRoleId(2);
        role.setRoleCode("USER");
        role.setRoleName("User");
        role.setRoleType("Business");
        role.setDataScope("SELF");
        when(sysRoleService.findById(2)).thenReturn(role);
    }

    private static SysUser user(String status) {
        SysUser user = new SysUser();
        user.setUserId(1L);
        user.setUsername("alice");
        user.setPassword("hash");
        user.setStatus(status);
        return user;
    }

    private static AuthWsService.LoginRequest loginRequest() {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername("alice");
        request.setPassword("Secret1!");
        return request;
    }
}
