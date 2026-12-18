package com.tutict.finalassignmentbackend.service.auth;

import com.tutict.finalassignmentbackend.config.NetWorkHandler;
import com.tutict.finalassignmentbackend.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentbackend.config.websocket.WsTicketService;
import com.tutict.finalassignmentbackend.entity.admin.SysUser;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.service.admin.*;
import com.tutict.finalassignmentbackend.service.audit.AuditLoginLogService;
import com.tutict.finalassignmentbackend.service.driver.DriverInformationService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthLogoutBoundaryTest {
    @Test
    void redisFailureStillClosesTicketsAndConnections() {
        TokenProvider tokens = mock(TokenProvider.class);
        SysUserService users = mock(SysUserService.class);
        RefreshTokenService refresh = mock(RefreshTokenService.class);
        TokenBlacklistService blacklist = mock(TokenBlacklistService.class);
        WsTicketService tickets = mock(WsTicketService.class);
        NetWorkHandler sockets = mock(NetWorkHandler.class);
        SysUser user = new SysUser();
        user.setUserId(42L);
        when(users.findByUsername("alice")).thenReturn(user);
        when(tokens.getExpirationMs("access")).thenReturn(60000L);
        doThrow(new IllegalStateException("redis unavailable"))
                .when(blacklist).blacklist("access", 60000L);
        AuthWsService auth = new AuthWsService(tokens, mock(AuditLoginLogService.class), users,
                mock(SysRoleService.class), mock(SysUserRoleService.class), mock(SysRequestHistoryMapper.class),
                mock(PasswordEncoder.class), refresh, blacklist, mock(DriverInformationService.class), tickets, sockets);

        assertThatThrownBy(() -> auth.logout("alice", "Bearer access")).isInstanceOf(RuntimeException.class);
        verify(refresh).revokeUserTokens(42L);
        verify(tickets).invalidateUserTickets("alice");
        verify(sockets).closeUserConnections("alice");
    }

    @Test
    void logoutDoesNotWrapCommittedRefreshRevocationInRedisTransaction() throws Exception {
        assertThat(AuthWsService.class.getMethod("logout", String.class, String.class)
                .getAnnotation(Transactional.class)).isNull();
        assertThat(RefreshTokenService.class.getMethod("revokeUserTokens", Long.class)
                .getAnnotation(Transactional.class)).isNotNull();
    }
}
