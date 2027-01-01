package com.tutict.finalassignmentcloud.auth.service;

import com.tutict.finalassignmentcloud.auth.client.AuditLogClient;
import com.tutict.finalassignmentcloud.auth.client.DriverClient;
import com.tutict.finalassignmentcloud.auth.client.RoleClient;
import com.tutict.finalassignmentcloud.exception.DependencyUnavailableException;
import com.tutict.finalassignmentcloud.auth.client.UserClient;
import com.tutict.finalassignmentcloud.auth.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentcloud.auth.exception.UsernameAlreadyExistsException;
import com.tutict.finalassignmentcloud.auth.reliability.RegistrationIdempotencyService;
import com.tutict.finalassignmentcloud.config.security.SecurityRoleUtils;
import com.tutict.finalassignmentcloud.config.websocket.WsAction;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserCreateRequest;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserView;
import com.tutict.finalassignmentcloud.dto.request.RefreshRequest;
import com.tutict.finalassignmentcloud.dto.response.TokenResponse;
import com.tutict.finalassignmentcloud.entity.AuditLoginLog;
import com.tutict.finalassignmentcloud.dto.response.SysUserResponse;
import com.tutict.finalassignmentcloud.dto.response.UserProfileResponse;
import com.tutict.finalassignmentcloud.entity.DriverInformation;
import com.tutict.finalassignmentcloud.entity.SysRole;
import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.entity.SysUserRole;
import com.tutict.finalassignmentcloud.enums.DataScope;
import com.tutict.finalassignmentcloud.enums.RoleType;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import feign.FeignException;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

@Service
public class AuthWsService {

    private static final Logger logger = Logger.getLogger(AuthWsService.class.getName());
    private static final Set<String> DRIVER_PROFILE_ROLES = Set.of("USER");
    private static final Set<String> STAFF_ROLES = Set.of(
            "SUPER_ADMIN",
            "ADMIN",
            "TRAFFIC_POLICE",
            "FINANCE",
            "APPEAL_REVIEWER"
    );

    private final TokenProvider tokenProvider;
    private final AuditLogClient auditLogClient;
    private final UserClient userClient;
    private final RoleClient roleClient;
    private final DriverClient driverClient;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final TokenBlacklistService tokenBlacklistService;
    private final RegistrationIdempotencyService registrationIdempotency;

    @Autowired
    public AuthWsService(TokenProvider tokenProvider,
                         AuditLogClient auditLogClient,
                         UserClient userClient,
                         RoleClient roleClient,
                         DriverClient driverClient,
                         PasswordEncoder passwordEncoder,
                         RefreshTokenService refreshTokenService,
                         TokenBlacklistService tokenBlacklistService,
                         RegistrationIdempotencyService registrationIdempotency) {
        this.tokenProvider = tokenProvider;
        this.auditLogClient = auditLogClient;
        this.userClient = userClient;
        this.roleClient = roleClient;
        this.driverClient = driverClient;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenService = refreshTokenService;
        this.tokenBlacklistService = tokenBlacklistService;
        this.registrationIdempotency = registrationIdempotency;
    }

    @CacheEvict(cacheNames = "AuthCache", allEntries = true)
    @WsAction(service = "AuthWsService", action = "login")
    public Map<String, Object> login(LoginRequest loginRequest) {
        validateLoginRequest(loginRequest);

        logger.info(() -> String.format("[WS] Attempting to authenticate user: %s", loginRequest.getUsername()));
        SysUser user = safeGetByUsername(loginRequest.getUsername());

        if (user != null && authenticateUser(user, loginRequest.getPassword())) {
            if (!isActiveUser(user)) {
                logger.severe(() -> String.format("Login rejected for inactive user: %s", loginRequest.getUsername()));
                recordFailedLogin(loginRequest.getUsername(), "ACCOUNT_INACTIVE");
                throw new BadCredentialsException("Invalid username or password.");
            }
            RoleAggregation aggregation = aggregateRoles(user.getUserId());
            List<String> roleNames = aggregation.getRoleNames();
            List<String> roleCodes = aggregation.getRoleCodes();
            if (roleCodes.isEmpty()) {
                logger.severe(() -> String.format("No roles found for user: %s", loginRequest.getUsername()));
                recordFailedLogin(loginRequest.getUsername(), "NO_ROLES_ASSIGNED");
                throw new RuntimeException("No roles assigned to user.");
            }
            String rolesString = String.join(",", roleCodes);
            String roleCodesCsv = String.join(",", roleCodes);
            String roleTypesCsv = String.join(",", aggregation.getRoleTypes());
            String dataScopeCode = aggregation.getDataScope().getCode();

            boolean claimsSupported = StringUtils.hasText(roleCodesCsv)
                    && StringUtils.hasText(roleTypesCsv)
                    && tokenProvider.validateRoleClaims(roleCodesCsv, roleTypesCsv, dataScopeCode);

            String jwtToken;
            if (claimsSupported) {
                jwtToken = tokenProvider.createEnhancedToken(user.getUsername(), roleCodesCsv, roleTypesCsv, dataScopeCode);
            } else {
                logger.warning(() -> String.format("Role claims are incomplete; falling back to base token for user=%s",
                        user.getUsername()));
                jwtToken = tokenProvider.createToken(user.getUsername(), rolesString);
            }
            String refreshToken = refreshTokenService.createRefreshToken(user.getUserId());

            boolean systemRole = tokenProvider.hasSystemRole(jwtToken);
            boolean businessRole = tokenProvider.hasBusinessRole(jwtToken);
            boolean hasDepartmentScope = tokenProvider.hasDataScopePermission(jwtToken, DataScope.DEPARTMENT);
            DriverInformation driver = resolveDriverForUser(user, aggregation);

            logger.info(() -> String.format("User authenticated successfully (WS): %s with roles: %s",
                    loginRequest.getUsername(), rolesString));
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            result.put("jwtToken", jwtToken);
            result.put("accessToken", jwtToken);
            result.put("refreshToken", refreshToken);
            result.put("tokenType", "Bearer");
            result.put("expiresIn", tokenProvider.getAccessTokenExpirationSeconds());
            result.put("refreshTokenExpiresIn", refreshTokenService.getRefreshTokenExpirationSeconds());
            result.put("username", user.getUsername());
            result.put("authUserId", user.getUserId());
            result.put("displayName", resolveDisplayName(user));
            result.put("driverId", driver != null ? driver.getDriverId() : null);
            result.put("driverName", driver != null ? driver.getName() : null);
            result.put("roles", aggregation.getRoleCodes());
            result.put("roleNames", roleNames);
            result.put("roleCodes", aggregation.getRoleCodes());
            result.put("roleTypes", aggregation.getRoleTypes());
            result.put("dataScope", dataScopeCode);
            result.put("systemRole", systemRole);
            result.put("businessRole", businessRole);
            result.put("departmentScope", hasDepartmentScope);
            return result;
        }

        logger.severe(() -> String.format("Authentication failed (WS) for user: %s", loginRequest.getUsername()));
        recordFailedLogin(loginRequest.getUsername(), "INVALID_CREDENTIALS");
        throw new BadCredentialsException("Invalid username or password.");
    }

    @Transactional
    public UserProfileResponse getCurrentUserProfile(String username) {
        if (!StringUtils.hasText(username)) {
            throw new IllegalStateException("User not found");
        }

        SysUser user = safeGetByUsername(username);
        if (user == null) {
            throw new IllegalStateException("User not found: " + username);
        }

        RoleAggregation aggregation = aggregateRoles(user.getUserId());
        DriverInformation driver = resolveDriverForUser(user, aggregation);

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

    @Transactional
    public UserProfileResponse getCurrentUserProfile(Authentication authentication) {
        if (!SecurityRoleUtils.isAuthenticated(authentication)) {
            throw new IllegalStateException("User not found");
        }

        SysUser user = safeGetByUsername(authentication.getName());
        if (user == null) {
            throw new IllegalStateException("User not found: " + authentication.getName());
        }

        RoleAggregation aggregation = aggregateRoles(user.getUserId());
        List<String> roleCodes = aggregation.getRoleCodes().isEmpty()
                ? rolesFromAuthentication(authentication)
                : aggregation.getRoleCodes();
        DriverInformation driver = shouldOwnDriverProfile(roleCodes) ? safeFindOrCreateLinkedDriver(user) : null;

        return UserProfileResponse.builder()
                .authUserId(user.getUserId())
                .username(user.getUsername())
                .displayName(resolveDisplayName(user))
                .email(user.getEmail())
                .phoneNumber(maskPhone(user.getContactNumber()))
                .roles(roleCodes)
                .driverId(driver != null ? driver.getDriverId() : null)
                .driverName(driver != null ? driver.getName() : null)
                .build();
    }

    // 注册跨 auth/user 两个服务：本地 @Transactional 只能回滚台账，回滚不了已建好的远程用户。
    // 因此不把远程副作用包进本地事务，改为“预留台账（已提交）→ 停用态建号 → 绑角色 → 激活 → 标记成功”，
    // 任一步失败都保持账号为 Inactive（登录/刷新只接受 Active），不留下可用的无角色账号。
    @CacheEvict(cacheNames = {"AuthCache", "usernameExistsCache"}, allEntries = true)
    @WsAction(service = "AuthWsService", action = "registerUser")
    public String registerUser(RegisterRequest registerRequest) {
        validateRegisterRequest(registerRequest);
        com.tutict.finalassignmentcloud.config.security.PasswordRules.requireNew(registerRequest.getPassword());
        logger.info(() -> String.format("Attempting to register user: %s", registerRequest.getUsername()));

        String idempotencyKey = registerRequest.getIdempotencyKey();
        if (StringUtils.hasText(idempotencyKey)) {
            try {
                registrationIdempotency.reserve(idempotencyKey, registerRequest.getUsername(),
                        registerRequest.getPassword());
            } catch (IdempotencyReplayException replay) {
                // 同一把幂等键的同一份注册请求此前已经完成，直接返回原结果，不再重复建号。
                logger.info(() -> String.format("Registration replayed for username: %s",
                        registerRequest.getUsername()));
                return "CREATED";
            }
        }

        if (safeGetByUsername(registerRequest.getUsername()) != null) {
            logger.severe(() -> String.format("Username already exists: %s", registerRequest.getUsername()));
            throw new UsernameAlreadyExistsException(registerRequest.getUsername());
        }

        // 公开注册只允许普通用户角色；角色提升必须由管理员在用户管理接口完成。
        if (StringUtils.hasText(registerRequest.getRole())
                && !"USER".equalsIgnoreCase(registerRequest.getRole().trim())) {
            logger.warning(() -> String.format(
                    "Ignoring requested role %s during public registration of %s",
                    registerRequest.getRole(), registerRequest.getUsername()));
        }
        // 角色解析/创建必须在建号之前完成：角色服务失败时不留下孤儿用户。
        SysRole role = resolveOrCreateRole("USER");

        InternalUserCreateRequest createRequest = new InternalUserCreateRequest();
        createRequest.setUsername(registerRequest.getUsername());
        createRequest.setPassword(passwordEncoder.encode(registerRequest.getPassword()));
        createRequest.setStatus("Inactive");
        createRequest.setCreatedAt(LocalDateTime.now());
        createRequest.setUpdatedAt(LocalDateTime.now());
        InternalUserProfile created = createUserInternal(createRequest, registerRequest.getUsername());
        SysUser savedUser = created == null ? null : created.toEntity();
        logger.info(() -> String.format("User created successfully: %s", registerRequest.getUsername()));

        if (savedUser == null || savedUser.getUserId() == null) {
            savedUser = safeGetByUsername(registerRequest.getUsername());
        }
        if (savedUser == null) {
            logger.warning(() -> String.format("Unable to load newly created user: %s", registerRequest.getUsername()));
            throw new RuntimeException("User creation failed; unable to load user info");
        }

        try {
            assignRole(savedUser, role);
            DriverInformation driver = driverClient.findOrCreateLinkedDriver(savedUser);
            if (driver == null || driver.getDriverId() == null)
                throw new DependencyUnavailableException("Driver registration did not return a linked record", null);
            updateUserStatus(savedUser.getUserId(), "Active");
        } catch (RuntimeException ex) {
            deactivateOrphanUser(savedUser.getUserId(), registerRequest.getUsername(), ex);
            throw ex;
        }

        if (StringUtils.hasText(idempotencyKey)) {
            registrationIdempotency.markSuccess(idempotencyKey, savedUser.getUserId());
        }
        logger.info(() -> String.format("User registered successfully: %s", registerRequest.getUsername()));
        return "CREATED";
    }

    private void updateUserStatus(Long userId, String status) {
        SysUser patch = new SysUser();
        patch.setUserId(userId);
        patch.setStatus(status);
        userClient.updateUser(userId, patch);
    }

    private void deactivateOrphanUser(Long userId, String username, RuntimeException cause) {
        if (userId == null) {
            return;
        }
        try {
            updateUserStatus(userId, "Inactive");
            logger.log(Level.SEVERE, "Registration failed after user creation; deactivated user id=" + userId
                    + " username=" + username, cause);
        } catch (RuntimeException compensationFailure) {
            cause.addSuppressed(compensationFailure);
            logger.log(Level.SEVERE, "Registration failed and compensating deactivation also failed for user id="
                    + userId + " username=" + username, compensationFailure);
        }
    }

    /**
     * 内部建号接口对所有失败都回 400，撞上并发注册的唯一键时只能再查一次用户名来区分。
     */
    private InternalUserProfile createUserInternal(InternalUserCreateRequest createRequest, String username) {
        try {
            return userClient.createUser(createRequest);
        } catch (FeignException.BadRequest ex) {
            if (safeGetByUsername(username) != null) {
                logger.warning(() -> String.format("Username already exists (concurrent registration): %s", username));
                throw new UsernameAlreadyExistsException(username);
            }
            throw ex;
        }
    }

    @Transactional
    public TokenResponse refresh(RefreshRequest request) {
        if (request == null || !StringUtils.hasText(request.getRefreshToken())) {
            throw new BadCredentialsException("Refresh token is required");
        }
        Long userId = refreshTokenService.validateRefreshToken(request.getRefreshToken());
        SysUser user = safeGetById(userId);
        if (user == null) {
            throw new BadCredentialsException("Refresh token user no longer exists");
        }
        if (!isActiveUser(user)) {
            throw new BadCredentialsException("Refresh token user is inactive");
        }

        RoleAggregation aggregation = aggregateRoles(user.getUserId());
        if (aggregation.getRoleNames().isEmpty()) {
            logger.severe(() -> String.format("No roles found for user: %s", user.getUsername()));
            throw new BadCredentialsException("Refresh token user has no roles assigned");
        }

        String accessToken = issueAccessToken(user, aggregation);
        String newRefreshToken = refreshTokenService.rotateRefreshToken(userId, request.getRefreshToken());

        return TokenResponse.builder()
                .accessToken(accessToken)
                .refreshToken(newRefreshToken)
                .expiresIn(tokenProvider.getAccessTokenExpirationSeconds())
                .tokenType("Bearer")
                .build();
    }

    @Transactional
    public void logout(String username, String bearerToken) {
        if (!StringUtils.hasText(username)) {
            throw new BadCredentialsException("Authenticated user is required");
        }
        SysUser user = safeGetByUsername(username);
        if (user == null) {
            throw new BadCredentialsException("Authenticated user no longer exists");
        }

        refreshTokenService.revokeUserTokens(user.getUserId());

        String token = extractBearerToken(bearerToken);
        long remaining = tokenProvider.getExpirationMs(token);
        try {
            tokenBlacklistService.blacklist(token, remaining);
        } catch (RuntimeException ex) {
            // 刷新令牌已经吊销，访问令牌黑名单写失败不能把整个登出事务回滚掉。
            logger.log(Level.WARNING, "Access token blacklist write failed during logout; refresh tokens remain revoked", ex);
        }
    }

    @CacheEvict(cacheNames = "AuthCache", allEntries = true)
    @WsAction(service = "AuthWsService", action = "getAllUsers")
    public List<SysUserResponse> getAllUsers() {
        logger.info("[WS] Fetching all users");
        List<SysUser> users = userClient.getAllUsers();
        if (users.isEmpty()) {
            logger.warning("No users found in the system");
        }
        return users.stream()
                .map(SysUserResponse::fromEntity)
                .toList();
    }

    private DriverInformation resolveDriverForUser(SysUser user, RoleAggregation aggregation) {
        if (!shouldOwnDriverProfile(aggregation)) {
            return null;
        }
        return safeFindOrCreateLinkedDriver(user);
    }

    private boolean shouldOwnDriverProfile(RoleAggregation aggregation) {
        if (aggregation == null || aggregation.getRoleCodes() == null || aggregation.getRoleCodes().isEmpty()) {
            return false;
        }
        return shouldOwnDriverProfile(aggregation.getRoleCodes());
    }

    private boolean shouldOwnDriverProfile(List<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            return false;
        }
        boolean userRole = roleCodes.stream().anyMatch(DRIVER_PROFILE_ROLES::contains);
        boolean staffRole = roleCodes.stream().anyMatch(STAFF_ROLES::contains);
        return userRole && !staffRole;
    }

    private List<String> rolesFromAuthentication(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(AuthWsService::normalizeRoleCode)
                .filter(role -> !role.isBlank())
                .distinct()
                .toList();
    }

    private DriverInformation safeFindOrCreateLinkedDriver(SysUser user) {
        if (user == null || user.getUserId() == null) {
            return null;
        }
        try {
            return driverClient.findOrCreateLinkedDriver(user);
        } catch (FeignException ex) {
            logger.log(Level.WARNING, "Failed to resolve linked driver for userId=" + user.getUserId(), ex);
            return null;
        }
    }

    private String resolveDisplayName(SysUser user) {
        if (user == null) {
            return null;
        }
        return StringUtils.hasText(user.getRealName()) ? user.getRealName() : user.getUsername();
    }

    private String maskPhone(String phoneNumber) {
        if (!StringUtils.hasText(phoneNumber)) {
            return phoneNumber;
        }
        String trimmed = phoneNumber.trim();
        if (trimmed.length() < 7) {
            return trimmed.charAt(0) + "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }

    private void validateLoginRequest(LoginRequest loginRequest) {
        Objects.requireNonNull(loginRequest, "Login request must not be null");
        if (!StringUtils.hasText(loginRequest.getUsername())) {
            logger.severe("Authentication failed: username is null or empty");
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (!StringUtils.hasText(loginRequest.getPassword())) {
            logger.severe("Authentication failed: password is null or empty");
            throw new IllegalArgumentException("Password must not be blank");
        }
    }

    private void validateRegisterRequest(RegisterRequest registerRequest) {
        Objects.requireNonNull(registerRequest, "Register request must not be null");
        if (!StringUtils.hasText(registerRequest.getUsername())) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (!StringUtils.hasText(registerRequest.getPassword())) {
            throw new IllegalArgumentException("Password must not be blank");
        }
    }

    private boolean authenticateUser(SysUser user, String password) {
        return StringUtils.hasText(user.getPassword()) && passwordEncoder.matches(password, user.getPassword());
    }

    private boolean isActiveUser(SysUser user) {
        return user != null && "Active".equalsIgnoreCase(user.getStatus());
    }

    private SysRole resolveOrCreateRole(String requestedRole) {
        String roleCode = StringUtils.hasText(requestedRole) ? requestedRole : "USER";
        SysRole role = safeGetRoleByCode(roleCode);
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
        return roleClient.create(newRole);
    }

    private void assignRole(SysUser user, SysRole role) {
        SysUserRole relation = new SysUserRole();
        relation.setUserId(user.getUserId());
        relation.setRoleId(role.getRoleId());
        relation.setCreatedAt(LocalDateTime.now());
        relation.setCreatedBy("AuthWsService");
        userClient.addUserRole(user.getUserId(), relation);
    }

    private void recordFailedLogin(String username, String reason) {
        AuditLoginLog loginLog = new AuditLoginLog();
        loginLog.setUsername(username);
        loginLog.setLoginTime(LocalDateTime.now());
        loginLog.setLoginResult("FAILED");
        loginLog.setFailureReason(reason);
        safeCreateAuditLog(loginLog);
    }

    private RoleAggregation aggregateRoles(Long userId) {
        if (userId == null) {
            return RoleAggregation.empty();
        }
        try {
            List<SysUserRole> relations = safeListUserRoles(userId);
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
                SysRole role = safeGetRoleById(relation.getRoleId().longValue());
                if (role == null) {
                    continue;
                }
                if (StringUtils.hasText(role.getRoleName())) {
                    roleNames.add(role.getRoleName());
                }
                String roleCode = resolveRoleCode(role);
                if (StringUtils.hasText(roleCode)) {
                    roleCodes.add(roleCode);
                }
                String roleType = resolveRoleType(role);
                if (StringUtils.hasText(roleType)) {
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
        } catch (DependencyUnavailableException ex) {
            throw ex;
        } catch (Exception ex) {
            logger.log(Level.WARNING, "Failed to aggregate roles for userId=" + userId, ex);
            return RoleAggregation.empty();
        }
    }

    private String resolveRoleCode(SysRole role) {
        if (role == null) {
            return null;
        }
        String code = StringUtils.hasText(role.getRoleCode()) ? role.getRoleCode() : role.getRoleName();
        if (!StringUtils.hasText(code)) {
            return null;
        }
        return normalizeRoleCode(code);
    }

    private static String normalizeRoleCode(String roleCode) {
        if (!StringUtils.hasText(roleCode)) {
            return "";
        }
        String normalized = roleCode.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            return normalized.substring("ROLE_".length());
        }
        return normalized;
    }

    private String resolveRoleType(SysRole role) {
        if (role == null || !StringUtils.hasText(role.getRoleType())) {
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

    private SysUser safeGetByUsername(String username) {
        if (!StringUtils.hasText(username)) {
            return null;
        }
        try {
            InternalUserView user = userClient.getAuthenticationView(username);
            return user == null ? null : user.toEntity();
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (FeignException ex) {
            rethrowIfUnavailable(ex);
            logger.log(Level.WARNING, "Failed to fetch user by username=" + username, ex);
            return null;
        }
    }

    private SysUser safeGetById(Long userId) {
        if (userId == null) {
            return null;
        }
        try {
            InternalUserProfile user = userClient.getById(userId);
            return user == null ? null : user.toEntity();
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (FeignException ex) {
            rethrowIfUnavailable(ex);
            logger.log(Level.WARNING, "Failed to fetch user by id=" + userId, ex);
            return null;
        }
    }

    private String issueAccessToken(SysUser user, RoleAggregation aggregation) {
        String rolesString = String.join(",", aggregation.getRoleCodes());
        String roleCodesCsv = String.join(",", aggregation.getRoleCodes());
        String roleTypesCsv = String.join(",", aggregation.getRoleTypes());
        String dataScopeCode = aggregation.getDataScope().getCode();

        boolean claimsSupported = StringUtils.hasText(roleCodesCsv)
                && StringUtils.hasText(roleTypesCsv)
                && tokenProvider.validateRoleClaims(roleCodesCsv, roleTypesCsv, dataScopeCode);
        if (claimsSupported) {
            return tokenProvider.createEnhancedToken(user.getUsername(), roleCodesCsv, roleTypesCsv, dataScopeCode);
        }
        logger.warning(() -> String.format("Role claims are incomplete; falling back to base token for user=%s",
                user.getUsername()));
        return tokenProvider.createToken(user.getUsername(), rolesString);
    }

    private String extractBearerToken(String bearerToken) {
        if (!StringUtils.hasText(bearerToken) || !bearerToken.startsWith("Bearer ")) {
            throw new BadCredentialsException("Bearer access token is required");
        }
        return bearerToken.substring(7);
    }

    private SysRole safeGetRoleById(Long roleId) {
        if (roleId == null) {
            return null;
        }
        try {
            return roleClient.getById(roleId);
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (FeignException ex) {
            rethrowIfUnavailable(ex);
            logger.log(Level.WARNING, "Failed to fetch role by id=" + roleId, ex);
            return null;
        }
    }

    private SysRole safeGetRoleByCode(String roleCode) {
        if (!StringUtils.hasText(roleCode)) {
            return null;
        }
        try {
            return roleClient.getByCode(roleCode);
        } catch (FeignException.NotFound ex) {
            return null;
        } catch (FeignException ex) {
            rethrowIfUnavailable(ex);
            logger.log(Level.WARNING, "Failed to fetch role by code=" + roleCode, ex);
            return null;
        }
    }

    private List<SysUserRole> safeListUserRoles(Long userId) {
        if (userId == null) {
            return List.of();
        }
        try {
            return userClient.listUserRoles(userId);
        } catch (FeignException.NotFound ex) {
            return List.of();
        } catch (FeignException ex) {
            rethrowIfUnavailable(ex);
            logger.log(Level.WARNING, "Failed to fetch user roles for userId=" + userId, ex);
            return List.of();
        }
    }

    private void safeCreateAuditLog(AuditLoginLog loginLog) {
        if (loginLog == null) {
            return;
        }
        try {
            auditLogClient.createLoginLog(loginLog);
        } catch (FeignException ex) {
            logger.log(Level.WARNING, "Failed to create audit login log", ex);
        }
    }


    private static void rethrowIfUnavailable(FeignException ex) {
        if (DependencyUnavailableException.unavailable(ex.status())) {
            throw new DependencyUnavailableException("Downstream dependency is unavailable", ex);
        }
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
