package finalassignmentbackend.controller;

import finalassignmentbackend.dto.*;
import finalassignmentbackend.entity.*;
import finalassignmentbackend.service.admin.SysRoleService;
import finalassignmentbackend.service.auth.*;
import finalassignmentbackend.service.payment.PaymentRecordService;
import finalassignmentbackend.testutil.AuthTestFixture;
import io.quarkus.security.AuthenticationFailedException;
import jakarta.ws.rs.core.SecurityContext;
import java.security.Principal;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AuthAccessRegressionTest {
    @Test void ordinaryUserCannotReadAnotherDriversPayments() throws Exception {
        PaymentRecordController controller = new PaymentRecordController();
        AuthTestFixture.set(controller, "paymentRecordService", new PaymentRecordService() {
            @Override public List<PaymentRecord> findByDriverId(Long id, int page, int size) { PaymentRecord row = new PaymentRecord(); row.setDriverId(id); return List.of(row); }
        });
        DriverAccessGuard guard = new DriverAccessGuard(new AuthWsService() {
            @Override public UserProfileResponse getCurrentUserProfile(String username) { return UserProfileResponse.builder().driverId(101L).build(); }
        });
        AuthTestFixture.set(controller, "driverAccessGuard", guard); AuthTestFixture.set(controller, "securityContext", user());
        assertEquals(403, controller.findByDriver(202L, 1, 20).getStatus());
        assertEquals(200, controller.findByDriver(101L, 1, 20).getStatus());
    }
    @Test void disabledUserCannotLogin() throws Exception {
        AuthWsService auth = AuthTestFixture.auth("Disabled");
        assertThrows(AuthenticationFailedException.class, () -> auth.login(login()));
    }
    @Test void disabledUserCannotRefresh() throws Exception {
        AuthWsService auth = AuthTestFixture.auth("Disabled");
        assertThrows(AuthenticationFailedException.class, () -> auth.refresh(refresh()));
    }
    @Test void activeUserKeepsTheCredentialContract() throws Exception {
        AuthWsService auth = AuthTestFixture.auth("Active");
        assertEquals("synthetic-access", auth.login(login()).get("accessToken"));
        assertEquals("synthetic-rotated", auth.refresh(refresh()).getRefreshToken());
    }
    @Test void refreshDatabaseFailureIs503() throws Exception {
        AuthController controller = controller(new AuthWsService() {
            @Override public TokenResponse refresh(RefreshRequest request) { throw new IllegalStateException("database unavailable"); }
        });
        assertEquals(503, controller.refresh(refresh()).getStatus());
    }
    @Test void roleDatabaseFailureIsNotAnInvalidPassword() throws Exception {
        AuthWsService auth = AuthTestFixture.auth("Active");
        AuthTestFixture.set(auth, "sysRoleService", new SysRoleService() {
            @Override public SysRole findById(Integer id) { throw new IllegalStateException("role database unavailable"); }
        });
        assertEquals(503, controller(auth).login(login()).getStatus());
    }
    @Test void failedRefreshRevocationStillAttemptsAccessRevocation() throws Exception {
        AuthWsService auth = AuthTestFixture.auth("Active"); AtomicBoolean blacklisted = new AtomicBoolean();
        AuthTestFixture.set(auth, "refreshTokenService", new RefreshTokenService() {
            @Override public void revokeUserTokens(Long id) { throw new IllegalStateException("token database unavailable"); }
        });
        AuthTestFixture.set(auth, "tokenProvider", new finalassignmentbackend.config.login.jwt.TokenProvider() {
            @Override public long getExpirationMs(String token) { return 60_000L; }
        });
        AuthTestFixture.set(auth, "tokenBlacklistService", new TokenBlacklistService() {
            @Override public void blacklist(String token, long ttl) { blacklisted.set(true); }
        });
        assertThrows(RuntimeException.class, () -> auth.logout("synthetic-user", "Bearer synthetic-access"));
        assertTrue(blacklisted.get());
    }
    @Test void httpLoginDoesNotChargeTheAccountWindowTwice() throws Exception {
        AuthController controller = controller(AuthTestFixture.auth("Active"));
        for (int i=0; i<8; i++) assertEquals(200, controller.login(login()).getStatus());
        assertEquals(429, controller.login(login()).getStatus());
    }
    @Test void sharedLoginDoesNotIssueCredentialsWhenBlacklistIsUnavailable() throws Exception {
        AuthWsService auth=AuthTestFixture.auth("Active");
        AuthTestFixture.set(auth,"tokenBlacklistService",new TokenBlacklistService() {
            @Override public boolean redisReachable() { return false; }
        });
        assertThrows(AuthFailure.class,()->auth.login(login()));
    }
    static AuthController controller(AuthWsService auth) throws Exception {
        AuthController controller = new AuthController();
        AuthTestFixture.set(controller, "authWsService", auth);
        AuthTestFixture.set(controller, "tokenBlacklistService", new TokenBlacklistService() { @Override public boolean redisReachable() { return true; } });
        AuthTestFixture.set(controller, "loginAttemptLimiter", new LoginAttemptLimiter());
        return controller;
    }
    private static AuthWsService.LoginRequest login() { AuthWsService.LoginRequest request = new AuthWsService.LoginRequest(); request.setUsername("synthetic-user"); request.setPassword("synthetic-password"); return request; }
    private static RefreshRequest refresh() { RefreshRequest request = new RefreshRequest(); request.setRefreshToken("synthetic-refresh"); return request; }
    private static SecurityContext user() { return new SecurityContext() {
        public Principal getUserPrincipal() { return () -> "synthetic-user"; }
        public boolean isUserInRole(String role) { return "USER".equals(role); }
        public boolean isSecure() { return false; }
        public String getAuthenticationScheme() { return "Bearer"; }
    }; }
}
