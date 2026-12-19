package com.tutict.finalassignmentbackend.integration.reliability;

import com.tutict.finalassignmentbackend.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.service.auth.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthLogoutTransactionIntegrationTest extends BaseIntegrationTest {
    @Autowired AuthWsService auth;
    @Autowired RefreshTokenService refresh;
    @Autowired TokenProvider tokens;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoSpyBean PqcTokenCrypto crypto;
    @MockitoBean TokenBlacklistService blacklist;

    @Test
    void redisFailureCannotRollBackRefreshRevocationInMysql() {
        Long userId = jdbc.queryForObject("SELECT user_id FROM sys_user WHERE username='admin'", Long.class);
        String raw = refresh.createRefreshToken(userId);
        doThrow(new IllegalStateException("redis unavailable")).when(blacklist).blacklist(anyString(), anyLong());
        assertThatThrownBy(() -> auth.logout("admin", "Bearer " + tokens.createToken("admin", "ADMIN")))
                .isInstanceOf(AuthDependencyUnavailableException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE user_id=? AND revoked=0", Long.class, userId)).isZero();
        assertThatThrownBy(() -> refresh.validateRefreshToken(raw))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
    }

    @Test
    void committedConcurrentRevocationCannotBeResurrectedByLegacyBackfill() {
        Long userId = jdbc.queryForObject("SELECT user_id FROM sys_user WHERE username='admin'", Long.class);
        String raw = refresh.createRefreshToken(userId);
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM refresh_tokens WHERE user_id=?", Long.class, userId);
        String encrypted = jdbc.queryForObject("SELECT token FROM refresh_tokens WHERE id=?", String.class, id);
        jdbc.update("UPDATE refresh_tokens SET lookup_digest=NULL WHERE id=?", id);
        TransactionTemplate independent = new TransactionTemplate(transactionManager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(call -> {
            independent.executeWithoutResult(status -> jdbc.update("UPDATE refresh_tokens SET revoked=1 WHERE id=?", id));
            return call.callRealMethod();
        }).when(crypto).decrypt(encrypted);
        try {
            assertThatThrownBy(() -> refresh.validateRefreshToken(raw))
                    .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
            assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE id=?", Boolean.class, id)).isTrue();
            assertThat(jdbc.queryForObject("SELECT lookup_digest FROM refresh_tokens WHERE id=?", String.class, id)).isNull();
        } finally {
            jdbc.update("DELETE FROM refresh_tokens WHERE id=?", id);
        }
    }
}
