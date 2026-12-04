package finalassignmentbackend.service.auth;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import finalassignmentbackend.config.websocket.WsAction;
import finalassignmentbackend.dto.RefreshRequest;
import finalassignmentbackend.dto.TokenResponse;
import finalassignmentbackend.dto.UserProfileResponse;
import finalassignmentbackend.dto.UserResponse;
import io.quarkus.security.AuthenticationFailedException;
import finalassignmentbackend.entity.AuditLoginLog;
import finalassignmentbackend.entity.DriverInformation;
import finalassignmentbackend.service.admin.SysRoleService;
import finalassignmentbackend.service.admin.SysUserRoleService;
import finalassignmentbackend.service.admin.SysUserService;
import finalassignmentbackend.service.audit.AuditLoginLogService;
import finalassignmentbackend.service.driver.DriverInformationService;

import finalassignmentbackend.entity.SysRole;
import finalassignmentbackend.entity.SysUser;
import finalassignmentbackend.entity.SysUserRole;
import finalassignmentbackend.enums.DataScope;
import finalassignmentbackend.enums.RoleType;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import lombok.Data;
import org.mindrot.jbcrypt.BCrypt;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@ApplicationScoped
@RegisterForReflection
public class AuthWsService {

    private static final Logger logger = Logger.getLogger(AuthWsService.class.getName());
    private static final int MAX_ROLE_PAGE_SIZE = 100;

    @Inject
    TokenProvider tokenProvider;

    @Inject
    AuditLoginLogService auditLoginLogService;

    @Inject
    SysUserService sysUserService;

    @Inject
    SysRoleService sysRoleService;

    @Inject
    SysUserRoleService sysUserRoleService;

    @Inject
    RefreshTokenService refreshTokenService;

    @Inject
    TokenBlacklistService tokenBlacklistService;

    @Inject
    DriverInformationService driverInformationService;

    @Inject
    LoginAttemptLimiter loginAttemptLimiter;

    @Inject
    finalassignmentbackend.reliability.LedgerExecutor ledgerExecutor;

    @WsAction(service = "AuthWsService", action = "login", allowAuthenticated = true)
    public Map<String, Object> login(LoginRequest loginRequest) {
        return login(loginRequest, "unknown");
    }

    public Map<String, Object> login(LoginRequest loginRequest, String remoteIp) {
        validateLoginRequest(loginRequest);
        requireBlacklistAvailable();
        long retryAfter = loginAttemptLimiter.reserveAccount(loginRequest.getUsername());
        if (retryAfter > 0) throw new LoginRateLimitedException(retryAfter);

        logger.info(() -> String.format("[WS] Attempting to authenticate user: %s", loginRequest.getUsername()));
        SysUser user = sysUserService.findByUsernameForAuthentication(loginRequest.getUsername());

        if (user != null) requireActiveUser(user);

        if (user != null && authenticateUser(user, loginRequest.getPassword())) {
            RoleAggregation aggregation = aggregateRoles(user.getUserId());
            List<String> roles = aggregation.getRoleNames();
            if (roles.isEmpty()) {
                logger.severe(() -> String.format("No roles found for user: %s", loginRequest.getUsername()));
                recordFailedLogin(loginRequest.getUsername(), "NO_ROLES_ASSIGNED", remoteIp);
                throw new AuthenticationFailedException("No roles assigned to user.");
            }
            String rolesString = String.join(",", aggregation.getRoleCodes());
            String dataScopeCode = aggregation.getDataScope().getCode();

            String jwtToken = issueAccessToken(user, aggregation, rolesString);
            String refreshToken = refreshTokenService.createRefreshToken(user.getUserId());

            boolean systemRole = tokenProvider.hasSystemRole(jwtToken);
            boolean businessRole = tokenProvider.hasBusinessRole(jwtToken);
            boolean hasDepartmentScope = tokenProvider.hasDataScopePermission(jwtToken, DataScope.DEPARTMENT);

            logger.info(() -> String.format("User authenticated successfully (WS): %s with roles: %s",
                    loginRequest.getUsername(), rolesString));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("jwtToken", jwtToken);
            result.put("accessToken", jwtToken);
            result.put("refreshToken", refreshToken);
            result.put("tokenType", "Bearer");
            result.put("expiresIn", tokenProvider.getAccessTokenExpirationSeconds());
            result.put("refreshTokenExpiresIn", refreshTokenService.getRefreshTokenExpirationSeconds());
            result.put("username", user.getUsername());
            result.put("authUserId", user.getUserId());
            DriverInformation linkedDriver = driverInformationService.findByAuthUserId(user.getUserId());
            result.put("driverId", linkedDriver != null ? linkedDriver.getDriverId() : null);
            result.put("roles", aggregation.getRoleCodes());
            result.put("roleNames", roles);
            result.put("roleCodes", aggregation.getRoleCodes());
            result.put("roleTypes", aggregation.getRoleTypes());
            result.put("dataScope", dataScopeCode);
            result.put("systemRole", systemRole);
            result.put("businessRole", businessRole);
            result.put("departmentScope", hasDepartmentScope);
            return result;
        }

        logger.severe(() -> String.format("Authentication failed (WS) for user: %s", loginRequest.getUsername()));
        recordFailedLogin(loginRequest.getUsername(), "INVALID_CREDENTIALS", remoteIp);
        throw new AuthenticationFailedException("Invalid username or password.");
    }

    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    @WsAction(service = "AuthWsService", action = "registerUser", roles = {"SUPER_ADMIN", "ADMIN"})
    public String registerUser(RegisterRequest registerRequest) {
        validateRegisterRequest(registerRequest);
        ledgerExecutor.execute(registerRequest.getIdempotencyKey(),
                new finalassignmentbackend.reliability.LedgerScope("USER_REGISTER", "POST", "/api/auth/register"),
                registerRequest, () -> registerInternal(registerRequest), SysUser::getUserId);
        return "CREATED";
    }

    private SysUser registerInternal(RegisterRequest registerRequest) {
        logger.info(() -> String.format("Attempting to register user: %s", registerRequest.getUsername()));

        if (sysUserService.findByUsername(registerRequest.getUsername()) != null) {
            logger.severe(() -> String.format("Username already exists: %s", registerRequest.getUsername()));
            throw new finalassignmentbackend.exception.BusinessException("CONFLICT", "Username already exists: " + registerRequest.getUsername());
        }

        SysUser newUser = new SysUser();
        newUser.setUsername(registerRequest.getUsername());
        newUser.setPassword(BCrypt.hashpw(registerRequest.getPassword(), BCrypt.gensalt()));
        newUser.setStatus("Active");
        newUser.setCreatedAt(LocalDateTime.now());
        newUser.setUpdatedAt(LocalDateTime.now());
        sysUserService.createSysUser(newUser);

        SysUser savedUser = sysUserService.findByUsername(registerRequest.getUsername());
        if (savedUser == null) {
            throw new RuntimeException("User creation failed");
        }

        SysRole role = resolveOrCreateRole("USER");
        assignRole(savedUser, role);

        logger.info(() -> String.format("User registered successfully: %s", registerRequest.getUsername()));
        return savedUser;
    }

    @WsAction(service = "AuthWsService", action = "getAllUsers", roles = {"SUPER_ADMIN", "ADMIN"})
    public List<UserResponse> getAllUsers() {
        logger.info("[WS] Fetching all users");
        List<SysUser> users = sysUserService.findAll();
        if (users.isEmpty()) {
            logger.warning("No users found in the system");
        }
        return users.stream().map(UserResponse::from).toList();
    }

    /**
     * 用有效的 refresh token 换取新的 access token，并轮换 refresh token（旧的即刻失效）。
     */
    @Transactional
    public TokenResponse refresh(RefreshRequest request) {
        if (request == null || isBlank(request.getRefreshToken())) {
            throw new AuthenticationFailedException("Refresh token is required");
        }
        requireBlacklistAvailable();
        Long userId = refreshTokenService.validateRefreshToken(request.getRefreshToken());
        SysUser user = sysUserService.findById(userId);
        if (user == null) {
            throw new AuthenticationFailedException("Refresh token user no longer exists");
        }
        requireActiveUser(user);

        RoleAggregation aggregation = aggregateRoles(user.getUserId());
        if (aggregation.getRoleNames().isEmpty()) {
            throw new AuthenticationFailedException("No roles assigned to user.");
        }
        String accessToken = issueAccessToken(user, aggregation, String.join(",", aggregation.getRoleCodes()));
        String newRefreshToken = refreshTokenService.rotateRefreshToken(userId, request.getRefreshToken());

        return TokenResponse.builder()
                .accessToken(accessToken)
                .refreshToken(newRefreshToken)
                .expiresIn(tokenProvider.getAccessTokenExpirationSeconds())
                .tokenType("Bearer")
                .build();
    }

    /**
     * 登出：撤销该用户所有 refresh token，并把当前 access token 加入黑名单直至其自然过期。
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void logout(String username, String bearerToken) {
        if (isBlank(username)) {
            throw new AuthenticationFailedException("Authenticated user is required");
        }
        String token = extractBearerToken(bearerToken);
        RuntimeException failure = null;
        try {
            SysUser user = sysUserService.findByUsername(username);
            if (user == null) throw new AuthenticationFailedException("Authenticated user no longer exists");
            refreshTokenService.revokeUserTokens(user.getUserId());
        } catch (RuntimeException error) { failure = error; }
        try { tokenBlacklistService.blacklist(token, tokenProvider.getExpirationMs(token)); }
        catch (RuntimeException error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
        if (failure != null) {
            if (failure instanceof AuthenticationFailedException && failure.getSuppressed().length == 0) throw failure;
            throw new AuthFailure(failure);
        }
    }

    /**
     * 返回当前登录用户的档案（身份 + 角色 + 绑定驾驶员）。
     */
    public UserProfileResponse getCurrentUserProfile(String username) {
        if (isBlank(username)) {
            throw new RuntimeException("User not found");
        }
        SysUser user = sysUserService.findByUsername(username);
        if (user == null) {
            throw new RuntimeException("User not found: " + username);
        }
        RoleAggregation aggregation = aggregateRoles(user.getUserId());
        DriverInformation driver = driverInformationService.findByAuthUserId(user.getUserId());
        return UserProfileResponse.builder()
                .authUserId(user.getUserId())
                .username(user.getUsername())
                .displayName(resolveDisplayName(user))
                .email(user.getEmail())
                .phoneNumber(maskPhone(user.getContactNumber()))
                .roles(aggregation.getRoleCodes())
                .driverId(driver != null ? driver.getDriverId() : null)
                .driverName(driver != null ? driver.getName() : null)
                .build();
    }

    private String issueAccessToken(SysUser user, RoleAggregation aggregation, String rolesString) {
        String roleCodesCsv = String.join(",", aggregation.getRoleCodes());
        String roleTypesCsv = String.join(",", aggregation.getRoleTypes());
        String dataScopeCode = aggregation.getDataScope().getCode();
        boolean claimsSupported = tokenProvider.validateRoleClaims(roleCodesCsv, roleTypesCsv, dataScopeCode);
        if (claimsSupported) {
            return tokenProvider.createEnhancedToken(user.getUsername(), roleCodesCsv, roleTypesCsv, dataScopeCode);
        }
        logger.warning(() -> String.format("Role claims incomplete, fallback to basic token for user=%s", user.getUsername()));
        return tokenProvider.createToken(user.getUsername(), rolesString);
    }

    private String extractBearerToken(String bearerToken) {
        if (isBlank(bearerToken) || !bearerToken.startsWith("Bearer ")) {
            throw new AuthenticationFailedException("Bearer access token is required");
        }
        return bearerToken.substring(7);
    }

    private String resolveDisplayName(SysUser user) {
        if (user == null) {
            return null;
        }
        return (user.getRealName() != null && !user.getRealName().isBlank()) ? user.getRealName() : user.getUsername();
    }

    private String maskPhone(String phoneNumber) {
        if (isBlank(phoneNumber)) {
            return phoneNumber;
        }
        String trimmed = phoneNumber.trim();
        if (trimmed.length() < 7) {
            return trimmed.charAt(0) + "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void validateLoginRequest(LoginRequest loginRequest) {
        if (loginRequest == null) throw new IllegalArgumentException("Login request must not be null");
        if (loginRequest.getUsername() == null || loginRequest.getUsername().isBlank()) {
            throw new IllegalArgumentException("Invalid username");
        }
        if (loginRequest.getPassword() == null || loginRequest.getPassword().isBlank()) {
            throw new IllegalArgumentException("Invalid password");
        }
    }

    private void validateRegisterRequest(RegisterRequest registerRequest) {
        if (registerRequest == null) throw new IllegalArgumentException("Register request must not be null");
        if (registerRequest.getUsername() == null || registerRequest.getUsername().isBlank()) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (registerRequest.getPassword() == null || registerRequest.getPassword().isBlank()) {
            throw new IllegalArgumentException("Password must not be blank");
        }
    }

    private boolean authenticateUser(SysUser user, String password) {
        String storedPassword = user.getPassword();
        if (storedPassword == null) {
            return false;
        }
        if (storedPassword.startsWith("$2a$") || storedPassword.startsWith("$2b$") || storedPassword.startsWith("$2y$")) {
            return BCrypt.checkpw(password, storedPassword);
        }
        return Objects.equals(storedPassword, password);
    }

    private static void requireActiveUser(SysUser user) {
        if (!"Active".equalsIgnoreCase(user.getStatus())) throw new AuthenticationFailedException("Account is inactive");
    }

    private void requireBlacklistAvailable() {
        if (!tokenBlacklistService.redisReachable()) throw new AuthFailure(new IllegalStateException("Token blacklist unavailable"));
    }

    private SysRole resolveOrCreateRole(String requestedRole) {
        String roleCode = (requestedRole == null || requestedRole.isBlank()) ? "USER" : requestedRole;
        SysRole role = sysRoleService.findByRoleCode(roleCode);
        if (role != null) {
            return role;
        }
        logger.info(() -> String.format("Role %s not found, creating automatically", roleCode));
        SysRole newRole = new SysRole();
        newRole.setRoleCode(roleCode);
        newRole.setRoleName(roleCode);
        newRole.setRoleDescription("AUTO_CREATED_BY_AUTH_WS");
        newRole.setRoleType("Custom");
        newRole.setStatus("Active");
        newRole.setCreatedAt(LocalDateTime.now());
        return sysRoleService.createSysRole(newRole);
    }

    private void assignRole(SysUser user, SysRole role) {
        SysUserRole relation = new SysUserRole();
        relation.setUserId(user.getUserId());
        relation.setRoleId(role.getRoleId());
        relation.setCreatedAt(LocalDateTime.now());
        relation.setCreatedBy("AuthWsService");
        sysUserRoleService.createRelation(relation);
    }

    private void recordFailedLogin(String username, String reason, String remoteIp) {
        AuditLoginLog loginLog = new AuditLoginLog();
        loginLog.setUsername(username);
        loginLog.setLoginIp(isBlank(remoteIp) ? "unknown" : remoteIp);
        loginLog.setLoginTime(LocalDateTime.now());
        loginLog.setLoginResult("FAILED");
        loginLog.setFailureReason(reason);
        auditLoginLogService.createAuditLoginLog(loginLog);
    }

    private RoleAggregation aggregateRoles(Long userId) {
        if (userId == null) {
            return RoleAggregation.empty();
        }
        try {
            List<SysUserRole> relations = sysUserRoleService.findByUserId(userId, 1, MAX_ROLE_PAGE_SIZE);
            if (relations == null || relations.isEmpty()) {
                return RoleAggregation.empty();
            }
            List<String> roleNames = new ArrayList<>();
            List<String> roleCodes = new ArrayList<>();
            List<String> roleTypes = new ArrayList<>();
            DataScope aggregatedScope = DataScope.SELF;

            for (SysUserRole relation : relations) {
                if (relation == null || relation.getRoleId() == null) {
                    continue;
                }
                SysRole role = sysRoleService.findById(relation.getRoleId());
                if (role == null) {
                    continue;
                }
                if (role.getRoleName() != null && !role.getRoleName().isBlank()) {
                    roleNames.add(role.getRoleName());
                }
                String roleCode = resolveRoleCode(role);
                if (roleCode != null && !roleCode.isBlank()) {
                    roleCodes.add(roleCode);
                }
                String roleType = resolveRoleType(role);
                if (roleType != null && !roleType.isBlank()) {
                    roleTypes.add(roleType);
                }
                DataScope requiredScope = resolveDataScope(role);
                aggregatedScope = widenScope(aggregatedScope, requiredScope);
            }

            return new RoleAggregation(
                    roleNames.stream().distinct().collect(Collectors.toList()),
                    roleCodes.stream().distinct().collect(Collectors.toList()),
                    roleTypes.stream().distinct().collect(Collectors.toList()),
                    aggregatedScope
            );
        } catch (RuntimeException ex) {
            logger.log(Level.WARNING, "Failed to aggregate roles for userId=" + userId, ex);
            throw new AuthFailure(ex);
        }
    }

    private String resolveRoleCode(SysRole role) {
        if (role == null) {
            return null;
        }
        String code = (role.getRoleCode() == null || role.getRoleCode().isBlank())
                ? role.getRoleName()
                : role.getRoleCode();
        return code == null ? null : code.trim().toUpperCase(Locale.ROOT);
    }

    private String resolveRoleType(SysRole role) {
        if (role == null || role.getRoleType() == null || role.getRoleType().isBlank()) {
            return RoleType.BUSINESS.getCode();
        }
        RoleType type = RoleType.fromCode(role.getRoleType());
        return type != null ? type.getCode() : RoleType.BUSINESS.getCode();
    }

    private DataScope resolveDataScope(SysRole role) {
        if (role == null) {
            return DataScope.SELF;
        }
        DataScope scope = DataScope.fromCode(role.getDataScope());
        return scope != null ? scope : DataScope.SELF;
    }

    private DataScope widenScope(DataScope current, DataScope candidate) {
        if (candidate == null) {
            return current;
        }
        if (current == null) {
            return candidate;
        }
        return scopeRank(candidate) > scopeRank(current) ? candidate : current;
    }

    private int scopeRank(DataScope scope) {
        if (scope == null) {
            return 0;
        }
        return switch (scope) {
            case CUSTOM -> 1;
            case SELF -> 2;
            case DEPARTMENT -> 3;
            case DEPARTMENT_AND_SUB -> 4;
            case ALL -> 5;
        };
    }

    private static class RoleAggregation {
        private final List<String> roleNames;
        private final List<String> roleCodes;
        private final List<String> roleTypes;
        private final DataScope dataScope;

        private RoleAggregation(List<String> roleNames, List<String> roleCodes, List<String> roleTypes, DataScope dataScope) {
            this.roleNames = roleNames;
            this.roleCodes = roleCodes;
            this.roleTypes = roleTypes;
            this.dataScope = dataScope == null ? DataScope.SELF : dataScope;
        }

        static RoleAggregation empty() {
            return new RoleAggregation(List.of(), List.of(), List.of(), DataScope.SELF);
        }

        List<String> getRoleNames() {
            return roleNames;
        }

        List<String> getRoleCodes() {
            return roleCodes;
        }

        List<String> getRoleTypes() {
            return roleTypes;
        }

        DataScope getDataScope() {
            return dataScope;
        }
    }

    @Data
    public static class LoginRequest {
        private String username;
        private String password;
    }

    @Data
    public static class RegisterRequest {
        private String username;
        private String password;
        private String role;
        private String idempotencyKey;
    }
}
