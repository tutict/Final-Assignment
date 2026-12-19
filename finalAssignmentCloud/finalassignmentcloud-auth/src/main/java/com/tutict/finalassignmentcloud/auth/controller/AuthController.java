package com.tutict.finalassignmentcloud.auth.controller;

import com.tutict.finalassignmentcloud.auth.config.websocket.WsTicketService;
import com.tutict.finalassignmentcloud.auth.exception.UsernameAlreadyExistsException;
import com.tutict.finalassignmentcloud.auth.service.AuthWsService;
import com.tutict.finalassignmentcloud.auth.service.TokenBlacklistService;
import com.tutict.finalassignmentcloud.config.security.SecurityRoleUtils;
import com.tutict.finalassignmentcloud.dto.request.RefreshRequest;
import com.tutict.finalassignmentcloud.dto.response.SysUserResponse;
import com.tutict.finalassignmentcloud.dto.response.TokenResponse;
import com.tutict.finalassignmentcloud.dto.response.UserProfileResponse;
import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.tutict.finalassignmentcloud.auth.security.auth.LoginAttemptGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication", description = "用户身份认证与注册接口")
public class AuthController {

    private static final Logger LOG = Logger.getLogger(AuthController.class.getName());
    private static final ExecutorService VIRTUAL_THREAD_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    private final AuthWsService authWsService;
    private final WsTicketService wsTicketService;
    private final TokenBlacklistService tokenBlacklistService;
    private final com.tutict.finalassignmentcloud.auth.reliability.AuthReliabilityMetrics metrics;
    private final LoginAttemptGuard loginAttemptGuard;

    public AuthController(AuthWsService authWsService,
                          WsTicketService wsTicketService,
                          TokenBlacklistService tokenBlacklistService,
                          com.tutict.finalassignmentcloud.auth.reliability.AuthReliabilityMetrics metrics,
                          LoginAttemptGuard loginAttemptGuard) {
        this.authWsService = authWsService;
        this.wsTicketService = wsTicketService;
        this.tokenBlacklistService = tokenBlacklistService;
        this.metrics = metrics;
        this.loginAttemptGuard = loginAttemptGuard;
    }

    private ResponseEntity<Map<String, Object>> redisDown() {
        metrics.dependencyTimeout();
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", "1")
                .body(Map.of("errorCode", "DEPENDENCY_TIMEOUT"));
    }

    @PostMapping("/login")
    @PermitAll
    @Async
    @Operation(
            summary = "用户登录",
            description = "允许用户通过用户名和密码登录，成功后返回携带角色信息的 JWT 令牌"
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "登录成功，返回包含令牌的结构化响应",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    example = "{\"jwtToken\":\"<token>\",\"username\":\"admin\",\"roles\":[\"ADMIN\"]}")))
            ,
            @ApiResponse(
                    responseCode = "400",
                    description = "请求参数缺失或无效",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object", example = "{\"error\":\"Username and password are required\"}")))
            ,
            @ApiResponse(
                    responseCode = "401",
                    description = "用户名或密码错误",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object", example = "{\"error\":\"Invalid credentials\"}")))
    })
    public CompletableFuture<ResponseEntity<Map<String, Object>>> login(
            @RequestBody
            @Parameter(description = "登录请求体，包含用户名和密码", required = true)
            AuthWsService.LoginRequest loginRequest,
            HttpServletRequest httpRequest) {
        if (loginRequest == null || loginRequest.getUsername() == null || loginRequest.getPassword() == null) {
            LOG.log(Level.WARNING, "Login request missing username or password");
            return CompletableFuture.completedFuture(
                    ResponseEntity.status(HttpStatus.BAD_REQUEST)
                            .body(Map.of("error", "Username and password are required")));
        }
        LoginAttemptGuard.LoginDecision decision = loginAttemptGuard.inspect(loginRequest.getUsername(), httpRequest);
        if (!decision.allowed()) {
            return CompletableFuture.completedFuture(ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", Long.toString(decision.retryAfterSeconds()))
                    .body(Map.of("errorCode", "LOGIN_RATE_LIMITED", "retryAfterSeconds", decision.retryAfterSeconds())));
        }

        return CompletableFuture.supplyAsync(() -> {
            if (!tokenBlacklistService.reachable()) {
                return redisDown();
            }
            try {
                Map<String, Object> result = authWsService.login(loginRequest);
                loginAttemptGuard.recordSuccess(decision);
                LOG.log(Level.INFO, "Login succeeded for username: {0}", loginRequest.getUsername());
                return ResponseEntity.ok(result);
            } catch (IllegalArgumentException ex) {
                LOG.log(Level.WARNING, "Login rejected for username: {0}, invalid request: {1}",
                        new Object[]{loginRequest.getUsername(), ex.getMessage()});
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(Map.of("error", String.valueOf(ex.getMessage()), "errorCode", "BAD_REQUEST"));
            } catch (com.tutict.finalassignmentcloud.exception.DependencyUnavailableException ex) {
                LOG.log(Level.WARNING, "Login failed for username: {0}, dependency unavailable: {1}",
                        new Object[]{loginRequest.getUsername(), ex.getMessage()});
                return redisDown();
            } catch (BadCredentialsException ex) {
                loginAttemptGuard.recordFailure(decision);
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "Invalid username or password."));
            } catch (Exception ex) {
                LOG.log(Level.SEVERE, "Login failed for username: {0}, error: {1}",
                        new Object[]{loginRequest.getUsername(), ex.getMessage()});
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(Map.of("error", "Invalid username or password."));
            }
        }, VIRTUAL_THREAD_EXECUTOR);
    }

    @PostMapping("/register")
    @PermitAll
    @Async
    @Transactional
    @Operation(
            summary = "用户注册",
            description = "注册新用户并自动分配角色。请求体带 idempotencyKey 时按幂等处理："
                    + "同一把键提交同一份注册请求只建一次号，重放直接返回原结果")
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "注册成功",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object", example = "{\"status\":\"CREATED\"}")))
            ,
            @ApiResponse(
                    responseCode = "409",
                    description = "用户名已存在，或幂等键被复用于不同的注册请求",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    example = "{\"error\":\"用户名已存在\",\"errorCode\":\"USERNAME_EXISTS\"}")))
            ,
            @ApiResponse(
                    responseCode = "400",
                    description = "请求参数不合法",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    example = "{\"error\":\"Username must not be blank\",\"errorCode\":\"BAD_REQUEST\"}")))
            ,
            @ApiResponse(
                    responseCode = "500",
                    description = "服务器内部错误",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    example = "{\"error\":\"注册失败，请稍后重试\",\"errorCode\":\"REGISTRATION_FAILED\"}")))
    })
    public CompletableFuture<ResponseEntity<Map<String, String>>> registerUser(
            @RequestBody
            @Parameter(description = "注册请求体，包含用户名、密码、角色以及幂等键", required = true)
            AuthWsService.RegisterRequest registerRequest) {
        if (registerRequest == null) {
            return CompletableFuture.completedFuture(ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", "Registration request is required", "errorCode", "BAD_REQUEST")));
        }
        return CompletableFuture.supplyAsync(() -> {
                    try {
                        String status = authWsService.registerUser(registerRequest);
                        LOG.log(Level.INFO, "Register succeeded for username: {0}", registerRequest.getUsername());
                        return ResponseEntity.status(HttpStatus.CREATED)
                                .body(Map.of("status", status));
                    } catch (UsernameAlreadyExistsException ex) {
                        LOG.log(Level.INFO, "Register rejected, username already exists: {0}",
                                registerRequest.getUsername());
                        return ResponseEntity.status(HttpStatus.CONFLICT)
                                .body(Map.of("error", "用户名已存在", "errorCode", "USERNAME_EXISTS"));
                    } catch (IdempotencyConflictException ex) {
                        LOG.log(Level.WARNING, "Register rejected, idempotency key reused with another payload: {0}",
                                registerRequest.getUsername());
                        return ResponseEntity.status(HttpStatus.CONFLICT)
                                .body(Map.of("error", "幂等键被复用于不同的注册请求", "errorCode",
                                        "IDEMPOTENCY_CONFLICT"));
                    } catch (IdempotencyInProgressException ex) {
                        LOG.log(Level.INFO, "Register in progress for username: {0}", registerRequest.getUsername());
                        return ResponseEntity.status(HttpStatus.CONFLICT)
                                .header("Retry-After", "1")
                                .body(Map.of("error", "同一注册请求正在处理中", "errorCode",
                                        "IDEMPOTENCY_IN_PROGRESS"));
                    } catch (IllegalArgumentException ex) {
                        LOG.log(Level.WARNING, "Register rejected, invalid request: {0}", ex.getMessage());
                        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                                .body(Map.of("error", String.valueOf(ex.getMessage()), "errorCode", "BAD_REQUEST"));
                    } catch (Exception ex) {
                        LOG.log(Level.SEVERE, "Register failed for username: {0}, error: {1}",
                                new Object[]{registerRequest.getUsername(), ex.getMessage()});
                        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                                .body(Map.of("error", "注册失败，请稍后重试", "errorCode", "REGISTRATION_FAILED"));
                    }
                }, VIRTUAL_THREAD_EXECUTOR)
                .exceptionally(throwable -> {
                    LOG.log(Level.SEVERE, "Unexpected error in registerUser for username: {0}, error: {1}",
                            new Object[]{registerRequest.getUsername(), throwable.getMessage()});
                    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .body(Map.of("error", "注册失败，请稍后重试", "errorCode", "REGISTRATION_FAILED"));
                });
    }

    @PostMapping("/refresh")
    @PermitAll
    @Operation(
            summary = "刷新访问令牌",
            description = "使用 refresh token 换取新的 access token，同时轮换 refresh token（旧 token 失效）"
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "刷新成功",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = TokenResponse.class)))
            ,
            @ApiResponse(
                    responseCode = "401",
                    description = "refresh token 无效、已过期或已被使用",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object",
                                    example = "{\"success\":false,\"errorCode\":\"BAD_CREDENTIALS\",\"message\":\"Invalid refresh token\"}")))
    })
    public ResponseEntity<com.tutict.finalassignmentcloud.dto.response.ApiResponse<TokenResponse>> refresh(
            @Valid @RequestBody RefreshRequest request) {
        if (!tokenBlacklistService.reachable()) {
            metrics.dependencyTimeout();
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1")
                    .body(com.tutict.finalassignmentcloud.dto.response.ApiResponse.error("DEPENDENCY_TIMEOUT", "Redis is unavailable"));
        }
        TokenResponse response = authWsService.refresh(request);
        return ResponseEntity.ok(com.tutict.finalassignmentcloud.dto.response.ApiResponse.ok(response));
    }

    @PostMapping("/logout")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "用户登出",
            description = "吊销该用户全部 refresh token 并将当前 access token 加入黑名单"
    )
    public ResponseEntity<com.tutict.finalassignmentcloud.dto.response.ApiResponse<Void>> logout(
            @RequestHeader("Authorization") String bearerToken,
            Authentication authentication) {
        if (!SecurityRoleUtils.isAuthenticated(authentication)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(com.tutict.finalassignmentcloud.dto.response.ApiResponse.error("UNAUTHORIZED", "Unauthorized"));
        }
        authWsService.logout(authentication.getName(), bearerToken);
        try {
            wsTicketService.revokeUserTickets(authentication.getName());
        } catch (RuntimeException unavailable) {
            metrics.dependencyTimeout();
            LOG.log(Level.WARNING, "WebSocket ticket revocation failed after refresh token logout", unavailable);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1")
                    .body(com.tutict.finalassignmentcloud.dto.response.ApiResponse.error(
                            "WS_TICKET_UNAVAILABLE", "WebSocket ticket revocation is unavailable"));
        }
        return ResponseEntity.ok(com.tutict.finalassignmentcloud.dto.response.ApiResponse.ok(null));
    }

    @GetMapping("/users")
    @RolesAllowed({"SUPER_ADMIN", "ADMIN"})
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "获取全部系统用户",
            description = "仅管理员角色可查询系统中所有用户的基本信息"
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "查询成功",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = SysUser.class)))
            ,
            @ApiResponse(
                    responseCode = "403",
                    description = "无访问权限",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(type = "object", example = "{\"error\":\"Access denied\"}")))
    })
    public ResponseEntity<List<SysUserResponse>> getAllUsers() {
        try {
            List<SysUserResponse> users = authWsService.getAllUsers();
            LOG.log(Level.INFO, "Fetched {0} users", users.size());
            return ResponseEntity.ok(users);
        } catch (Exception ex) {
            LOG.log(Level.SEVERE, "GetAllUsers failed: {0}", ex.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(List.of());
        }
    }

    @GetMapping("/me")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(summary = "Get current user profile")
    public ResponseEntity<com.tutict.finalassignmentcloud.dto.response.ApiResponse<UserProfileResponse>> getCurrentUser(
            Authentication authentication) {
        if (!SecurityRoleUtils.isAuthenticated(authentication)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(com.tutict.finalassignmentcloud.dto.response.ApiResponse.error("UNAUTHORIZED", "Unauthorized"));
        }
        UserProfileResponse profile = authWsService.getCurrentUserProfile(authentication);
        return ResponseEntity.ok(com.tutict.finalassignmentcloud.dto.response.ApiResponse.ok(profile));
    }

    @PostMapping("/ws-ticket")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "签发WebSocket连接票据",
            description = "为已认证用户签发一次性WebSocket连接票据，有效期30秒"
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "票据签发成功",
                    content = @Content(mediaType = "application/json")),
            @ApiResponse(
                    responseCode = "401",
                    description = "未认证",
                    content = @Content(mediaType = "application/json"))
    })
    public ResponseEntity<com.tutict.finalassignmentcloud.dto.response.ApiResponse<Map<String, String>>> issueWsTicket(
            Authentication authentication) {
        if (!SecurityRoleUtils.isAuthenticated(authentication)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(com.tutict.finalassignmentcloud.dto.response.ApiResponse.error("UNAUTHORIZED", "Unauthorized"));
        }
        List<String> roles = authentication.getAuthorities().stream()
                .map(authority -> authority.getAuthority())
                .toList();
        WsTicketService.Ticket ticket = wsTicketService.issue(authentication.getName(), roles);
        return ResponseEntity.ok(com.tutict.finalassignmentcloud.dto.response.ApiResponse.ok(Map.of(
                "ticket", ticket.value(),
                "expiresAt", ticket.expiresAt().toString()
        )));
    }
}
