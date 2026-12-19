package finalassignmentbackend.testutil;

import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.entity.*;
import finalassignmentbackend.enums.DataScope;
import finalassignmentbackend.service.admin.*;
import finalassignmentbackend.service.auth.*;
import finalassignmentbackend.service.driver.DriverInformationService;
import java.lang.reflect.Field;
import java.util.*;

public final class AuthTestFixture {
    private AuthTestFixture() { }
    public static AuthWsService auth(String status) throws Exception {
        AuthWsService auth = new AuthWsService(); SysUser user = new SysUser();
        set(auth, "loginAttemptLimiter", new LoginAttemptLimiter());
        set(auth, "tokenBlacklistService", new TokenBlacklistService() { @Override public boolean redisReachable() { return true; } });
        user.setUserId(6L); user.setUsername("synthetic-user"); user.setPassword("synthetic-password"); user.setStatus(status);
        set(auth, "sysUserService", new SysUserService() {
            @Override public SysUser findByUsernameForAuthentication(String username) { return user; }
            @Override public SysUser findById(Long id) { return user; }
            @Override public SysUser findByUsername(String username) { return user; }
        });
        set(auth, "sysUserRoleService", new SysUserRoleService() {
            @Override public List<SysUserRole> findByUserId(Long id, int page, int size) { SysUserRole relation = new SysUserRole(); relation.setRoleId(1); return List.of(relation); }
        });
        set(auth, "sysRoleService", new SysRoleService() {
            @Override public SysRole findById(Integer id) { SysRole role = new SysRole(); role.setRoleId(1); role.setRoleName("USER"); role.setRoleCode("USER"); role.setRoleType("BUSINESS"); role.setDataScope("SELF"); return role; }
        });
        set(auth, "refreshTokenService", new RefreshTokenService() {
            @Override public Long validateRefreshToken(String raw) { return 6L; }
            @Override public String createRefreshToken(Long id) { return "synthetic-refresh"; }
            @Override public String rotateRefreshToken(Long id, String raw) { return "synthetic-rotated"; }
            @Override public long getRefreshTokenExpirationSeconds() { return 3600; }
        });
        set(auth, "tokenProvider", new TokenProvider() {
            @Override public boolean validateRoleClaims(String roles, String types, String scope) { return false; }
            @Override public String createToken(String username, String roles) { return "synthetic-access"; }
            @Override public boolean hasSystemRole(String token) { return false; }
            @Override public boolean hasBusinessRole(String token) { return true; }
            @Override public boolean hasDataScopePermission(String token, DataScope scope) { return true; }
            @Override public long getAccessTokenExpirationSeconds() { return 900; }
        });
        set(auth, "driverInformationService", new DriverInformationService() {
            @Override public DriverInformation findByAuthUserId(Long id) { DriverInformation row = new DriverInformation(); row.setDriverId(101L); return row; }
        });
        return auth;
    }
    public static void set(Object object, String name, Object value) throws Exception {
        Field field = findField(object.getClass(), name); field.setAccessible(true); field.set(object, value);
    }
    public static Object get(Object object, String name) throws Exception {
        Field field = findField(object.getClass(), name); field.setAccessible(true); return field.get(object);
    }
    private static Field findField(Class<?> type, String name) throws Exception {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try { return current.getDeclaredField(name); } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
}
