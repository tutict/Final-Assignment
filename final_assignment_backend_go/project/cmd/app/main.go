package main

import (
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"gorm.io/gorm"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	config "final_assignment_backend_go/project/configs"
	authcfg "final_assignment_backend_go/project/configs/auth"
	"final_assignment_backend_go/project/configs/docker"
	redisconfig "final_assignment_backend_go/project/configs/redis"
	"final_assignment_backend_go/project/global_exception"
	"final_assignment_backend_go/project/internal/ai"
	"final_assignment_backend_go/project/internal/ai/agent"
	"final_assignment_backend_go/project/internal/ai/guardrail"
	appapi "final_assignment_backend_go/project/internal/app"
	"final_assignment_backend_go/project/internal/auth"
	aiconfig "final_assignment_backend_go/project/internal/config"
	"final_assignment_backend_go/project/internal/domain"
	gozeroconfig "final_assignment_backend_go/project/internal/gozero/config"
	gozerorag "final_assignment_backend_go/project/internal/gozero/rag"
	"final_assignment_backend_go/project/internal/handler"
	"final_assignment_backend_go/project/internal/provider"
	"final_assignment_backend_go/project/internal/realtime"
	"final_assignment_backend_go/project/internal/reliability"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/admin"
	aisvc "final_assignment_backend_go/project/internal/service/ai"
	"final_assignment_backend_go/project/internal/service/appeal"
	authsvc "final_assignment_backend_go/project/internal/service/auth"
	"final_assignment_backend_go/project/internal/service/business"
	"final_assignment_backend_go/project/internal/service/offense"
	ragsvc "final_assignment_backend_go/project/internal/service/rag"

	"github.com/gin-gonic/gin"
	"github.com/gorilla/websocket"
	"github.com/zeromicro/go-zero/core/conf"
)

func newRouter() *gin.Engine {
	router := gin.New()
	router.Use(
		gin.LoggerWithConfig(gin.LoggerConfig{SkipQueryString: true}),
		gin.Recovery(),
		handler.RequestBodyLimit(1024*1024, 9*1024*1024),
	)
	return router
}

func buildGuardrail(aiProvider aisvc.AiProvider, cfg *aiconfig.AiChatConfig) *guardrail.Stage {
	policy := guardrail.CitationPolicy{EnforcementEnabled: cfg.CitationEnforcementEnabled}
	var verifier *guardrail.Verifier
	if completer, ok := aiProvider.(aisvc.IsolatedCompleter); ok {
		verifier = guardrail.NewVerifier(
			completer,
			cfg.TopicVerificationEnabled,
			cfg.TopicModel,
			cfg.TopicTimeout,
		)
	} else if cfg.TopicVerificationEnabled && strings.TrimSpace(cfg.TopicModel) != "" {
		log.Printf("[WARNING] Topic verification stays off: provider %T does not support isolated completion", aiProvider)
	}
	return &guardrail.Stage{Policy: policy, Verifier: verifier}
}

func main() {
	// 初始化数据库
	db := config.InitDB()
	if err := business.NewConsultationFeedbackService(db).EnsureTable(); err != nil {
		log.Fatalf("initialize consultation_feedback: %v", err)
	}
	tokenProvider := initTokenProvider()

	// 初始化 Docker 容器
	runner := docker.NewRunDocker()
	runner.Init()

	// 初始化 Redis
	redisCfg := redisconfig.NewRedisConfig()
	if err := redisCfg.InitRedis(); err != nil {
		log.Fatalf("Failed to connect to Redis: %v", err)
	}

	// 加载 go-zero 配置文件
	var gozeroConf gozeroconfig.Config
	configFile := "project/etc/gozero-api.yaml"
	conf.MustLoad(configFile, &gozeroConf)

	// 初始化 RAG Runtime
	ragRuntime, err := gozerorag.NewRuntime(gozeroConf.Rag)
	if err != nil {
		log.Printf("[WARNING] Failed to initialize RAG runtime: %v", err)
		ragRuntime = gozerorag.DisabledRuntime()
	}
	defer ragRuntime.Close()

	// 加载 AI Chat 配置
	aiChatConfig := aiconfig.LoadFromEnv()

	// 初始化 AI Provider
	providerFactory := provider.NewFactory(aiChatConfig)
	aiProvider, err := providerFactory.CreateProvider()
	if err != nil {
		log.Printf("[WARNING] Failed to initialize AI provider: %v", err)
	}

	// 将 RAG Runtime 转换为 AiChatRagQuerier
	var ragQuerier aisvc.AiChatRagQuerier
	if ragRuntime.Enabled && ragRuntime.Query != nil {
		ragQuerier = ragRuntime.Query
	}

	// 转换配置 - 使用默认值
	chatServiceConfig := aisvc.AiChatConfig{
		StreamingEnabled:          true,
		ProviderPrimary:           aiChatConfig.ProviderType,
		ProviderTimeout:           30 * time.Second,
		ProviderStreamingTimeout:  2 * time.Minute,
		ProviderRetryAttempts:     3,
		KeepaliveInterval:         aiChatConfig.StreamKeepaliveInterval,
		PromptContextTokenBudget:  aiChatConfig.RAGTokenBudget,
		MockDelay:                 100 * time.Millisecond,
		OllamaEnabled:             aiChatConfig.ProviderType == "ollama",
		OllamaBaseURL:             aiChatConfig.ProviderURL,
		OllamaChatModel:           aiChatConfig.ProviderModel,
		OpenAICompatibleEnabled:   aiChatConfig.ProviderType == "openai",
		OpenAICompatibleAPIKey:    aiChatConfig.ProviderAPIKey,
		OpenAICompatibleChatModel: aiChatConfig.ProviderModel,
		Temperature:               aiChatConfig.ProviderTemperature,
	}

	// 初始化 Chat Pipeline
	var chatPipeline *ai.ChatPipeline
	if aiProvider != nil {
		chatPipeline, err = ai.NewChatPipeline(ragQuerier, aiProvider, chatServiceConfig)
		if err != nil {
			log.Printf("[WARNING] Failed to initialize chat pipeline: %v", err)
		} else {
			if aiChatConfig.AgentEnabled {
				facade := &agent.DomainFacade{
					DB:      db,
					Offense: offense.NewOffenseInformationService(repo.NewOffenseInformationRepo(db)),
					Fine:    offense.NewFineInformationService(repo.NewFineInformationRepo(db)),
					Appeal:  appeal.NewAppealManagementService(repo.NewAppealManagementRepo(db)),
				}
				chatPipeline.SetAgent(agent.NewRuntime(facade))
			} else {
				log.Println("[INFO] AI agent disabled; running pure-RAG chat")
			}
			chatPipeline.SetGuardrail(buildGuardrail(aiProvider, aiChatConfig))
		}
	}

	// 初始化 WebSocket Ticket Service (30秒过期时间)
	wsTicketService := auth.NewWsTicketService(30 * time.Second)

	// 初始化 PQC 组件：ML-KEM 信封加密（refresh token 静态加密）+ access token 黑名单
	pqcCrypto, err := auth.NewPqcTokenCryptoWithPolicy(envOrDefault("ML_KEM_PUBLIC_KEY", ""), envOrDefault("ML_KEM_PRIVATE_KEY", ""), requirePersistentPQC())
	if err != nil {
		log.Fatalf("Failed to initialize ML-KEM crypto: %v", err)
	}
	// AutoMigrate 复用 Spring/Quarkus 共享的 refresh_tokens 表（schema 已存在则仅校验）
	if err := db.AutoMigrate(&domain.RefreshToken{}); err != nil {
		log.Printf("[WARNING] AutoMigrate refresh_tokens failed: %v", err)
	}
	refreshTokenRepo := repo.NewRefreshTokenRepo(db)
	refreshTokenService := authsvc.NewRefreshTokenService(refreshTokenRepo, pqcCrypto, envInt64OrDefault("JWT_REFRESH_EXPIRATION", 604800))
	// Redis down defaults to fail-closed. Login, refresh, and writes without a
	// local revocation cache return 503. Ordinary GETs stay with DecideAccess.
	// Set TOKEN_BLACKLIST_FAIL_OPEN=true only for the old no-Redis dev bypass.
	var blacklistService *authsvc.TokenBlacklistService
	if redisCfg.Disabled {
		log.Println("[INFO] Redis disabled; token revocation is process-local only")
		blacklistService = authsvc.NewLocalTokenBlacklistService()
	} else {
		blacklistService = authsvc.NewTokenBlacklistService(redisCfg.Blacklist, envOrDefault("TOKEN_BLACKLIST_FAIL_OPEN", "false") == "true")
	}

	// 初始化用户和认证服务
	userService := admin.NewUserManagementService(repo.NewUserManagementRepo(db))
	authService := authsvc.NewAuthWsService(repo.NewAuthAccountRepo(db), tokenProvider)
	authService.SetRefreshTokenService(refreshTokenService)
	authService.SetTokenBlacklistService(blacklistService)
	defer tokenProvider.StopRotation()
	authHandler := handler.NewAuthHandler(authService)

	// 创建路由
	router := newRouter()
	router.Use(devCorsMiddleware())
	router.Use(handler.FlexibleLocalTimeBody())
	router.Use(global_exception.GlobalExceptionHandler())
	router.Use(optionalPrincipal(tokenProvider, blacklistService, repo.NewAuthAccountRepo(db)))

	// 公开路由
	router.Use(reliability.Trace())
	router.Use(reliability.ObserveResponses())
	loadShed := true
	switch strings.ToLower(envOrDefault("RELIABILITY_LOAD_SHED", "true")) {
	case "false", "0", "no":
		loadShed = false
	}
	router.Use(reliability.LoadShed(db, loadShed))
	health := reliability.Health(db)
	router.GET("/actuator/health", health)
	router.GET("/actuator/health/liveness", reliability.Liveness)
	router.GET("/actuator/health/readiness", health)
	router.GET("/api/actuator/health", health)
	router.POST("/api/auth/login", reliability.LoginRateLimit(), reliability.RequireProbe(blacklistService.Reachable), authHandler.Login)
	router.POST("/api/auth/register", authHandler.RegisterUser)
	router.POST("/api/auth/refresh", reliability.RequireProbe(blacklistService.Reachable), authHandler.Refresh)

	// AI Chat 路由（如果已初始化）
	var aiChatHandler *handler.AiChatHandler
	if chatPipeline != nil {
		aiChatHandler = handler.NewAiChatHandler(chatPipeline)
		handler.RegisterAiChatRoutes(router, aiChatHandler)
	}

	// WebSocket Ticket 校验/统计为公开只读接口；签发需要登录后从 JWT 派生身份。
	router.GET("/api/ws-ticket/validate", handler.NewWsTicketHandler(wsTicketService).ValidateTicket)
	router.GET("/api/ws-ticket/stats", handler.NewWsTicketHandler(wsTicketService).GetStats)
	registerAccountEventBusRoute(router, repo.NewAuthAccountRepo(db), wsTicketService)

	// 需要认证的路由
	router.Use(requiredPrincipal(tokenProvider, blacklistService, repo.NewAuthAccountRepo(db)), accessPolicy())
	// 动作编排按登录角色返回导航动作，匿名请求 401，对齐 Spring 的鉴权语义。
	if aiChatHandler != nil {
		router.GET("/api/ai/chat/actions", aiChatHandler.GetChatActions)
	}
	// RAG 查询需要登录：检索身份来自 JWT，对齐 Spring 的 401 语义
	router.POST("/api/rag/query", ragQueryHandler(ragRuntime))
	router.POST("/api/ws-ticket", handler.NewWsTicketHandler(wsTicketService).IssueTicketFromAuth)
	router.GET("/actuator/prometheus", reliability.Prometheus(db))
	router.POST("/actuator/ledgerReconcile", reliability.LedgerReconcile(func() (int, error) {
		return reliability.ReconcileStale(db, time.Now())
	}))
	router.POST("/api/auth/logout", authHandler.Logout)
	router.GET("/api/auth/users", authHandler.GetAllUsers)
	router.GET("/api/auth/me", authHandler.GetCurrentUser)
	appapi.RegisterHTTP(router, db, userService, authService, ragRuntime)

	// 创建 HTTP 服务器
	server := newHTTPServer(":"+envOrDefault("PORT", "8080"), router, aiChatConfig.ServerReadTimeout)
	listener, err := net.Listen("tcp", server.Addr)
	if err != nil {
		log.Fatalf("Server failed to start: %v", err)
	}

	// 在 goroutine 中启动服务器
	go func() {
		log.Printf("[INFO] Go backend started on http://localhost%s", server.Addr)
		log.Println("[INFO] Available endpoints:")
		log.Println("[INFO]   - GET  /api/actuator/health")
		log.Println("[INFO]   - POST /api/auth/login")
		log.Println("[INFO]   - POST /api/auth/register")
		if chatPipeline != nil {
			log.Println("[INFO]   - POST /api/ai/chat/stream")
			log.Println("[INFO]   - GET  /api/ai/chat/actions")
		}
		log.Println("[INFO]   - POST /api/ws-ticket")
		log.Println("[INFO]   - POST /api/rag/query")
		if err := server.Serve(listener); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("Server failed to start: %v", err)
		}
	}()

	// 优雅关闭：监听系统信号
	quit := make(chan os.Signal, 1)
	signal.Notify(quit, syscall.SIGINT, syscall.SIGTERM)
	<-quit
	log.Println("Shutting down server...")

	// 关闭服务器
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := server.Shutdown(ctx); err != nil {
		log.Printf("Server shutdown error: %v", err)
	}

	// 停止 Docker 容器
	log.Println("Stopping Docker containers...")
	runner.StopContainers()

	log.Println("Server stopped gracefully")
}

func devCorsMiddleware() gin.HandlerFunc {
	return func(c *gin.Context) {
		origin := strings.TrimSpace(c.GetHeader("Origin"))
		if isAllowedBrowserOrigin(origin) {
			c.Header("Access-Control-Allow-Origin", origin)
			c.Header("Vary", "Origin")
		}
		c.Header("Access-Control-Allow-Headers", "Authorization, X-Requested-With, Sec-WebSocket-Key, Sec-WebSocket-Version, Sec-WebSocket-Protocol, Content-Type, Accept, Cache-Control, Idempotency-Key, X-Trace-Id")
		c.Header("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
		c.Header("Access-Control-Expose-Headers", "X-Trace-Id")
		if isAllowedBrowserOrigin(origin) && origin != "" {
			c.Header("Access-Control-Allow-Credentials", "true")
		}
		c.Header("Access-Control-Max-Age", "3600")
		if c.Request.Method == http.MethodOptions {
			c.AbortWithStatus(http.StatusNoContent)
			return
		}
		c.Next()
	}
}

func registerEventBusRoute(router *gin.Engine, ticketServices ...*auth.WsTicketService) {
	registerAccountEventBusRoute(router, nil, ticketServices...)
}

func registerAccountEventBusRoute(router *gin.Engine, accounts *repo.AuthAccountRepo, ticketServices ...*auth.WsTicketService) {
	upgrader := websocket.Upgrader{
		ReadBufferSize:  1024,
		WriteBufferSize: 1024,
		CheckOrigin: func(r *http.Request) bool {
			return isAllowedBrowserOrigin(r.Header.Get("Origin"))
		},
	}

	router.GET("/eventbus/websocket", func(c *gin.Context) {
		accountID := c.GetUint64("authUserID")
		if value := c.Query("ws_ticket"); value != "" {
			if len(ticketServices) == 0 {
				c.AbortWithStatus(http.StatusUnauthorized)
				return
			}
			ticket, ok := ticketServices[0].Consume(value)
			if !ok {
				c.AbortWithStatus(http.StatusUnauthorized)
				return
			}
			accountID = ticket.AccountID
		}
		if accountID == 0 {
			c.AbortWithStatus(http.StatusUnauthorized)
			return
		}
		if status := eventAccountStatus(accounts, accountID); status != 0 {
			c.AbortWithStatus(status)
			return
		}
		// Subscribe before the client can observe HTTP 101, so events emitted
		// during the upgrade remain buffered. Failed upgrades cancel as well.
		events, cancel := realtime.Default.Subscribe(accountID)
		defer cancel()
		conn, err := upgrader.Upgrade(c.Writer, c.Request, nil)
		if err != nil {
			return
		}
		defer conn.Close()
		conn.SetReadLimit(16384)

		done := make(chan struct{})
		go func() {
			defer close(done)
			for {
				if _, _, err := conn.ReadMessage(); err != nil {
					return
				}
			}
		}()

		ping := time.NewTicker(25 * time.Second)
		defer ping.Stop()
		for {
			select {
			case <-c.Request.Context().Done():
				return
			case <-done:
				return
			case event, ok := <-events:
				if !ok {
					return
				}
				if eventAccountStatus(accounts, accountID) != 0 {
					return
				}
				if err := conn.SetWriteDeadline(time.Now().Add(5 * time.Second)); err != nil {
					return
				}
				if err := conn.WriteJSON(event); err != nil {
					return
				}
			case <-ping.C:
				_ = conn.WriteControl(websocket.PingMessage, nil, time.Now().Add(5*time.Second))
			}
		}
	})
}

// A connected recipient must still be active when a private event is sent.
func eventAccountStatus(accounts *repo.AuthAccountRepo, accountID uint64) int {
	if accounts == nil {
		return 0
	}
	user, err := accounts.FindByID(accountID)
	if errors.Is(err, gorm.ErrRecordNotFound) {
		return http.StatusUnauthorized
	}
	if err != nil {
		return http.StatusServiceUnavailable
	}
	if !authsvc.IsActiveUser(user.Status) {
		return http.StatusUnauthorized
	}
	return 0
}

func isAllowedBrowserOrigin(origin string) bool {
	origin = strings.TrimSpace(origin)
	if origin == "" {
		return true
	}
	for _, allowed := range allowedBrowserOrigins() {
		if origin == allowed {
			return true
		}
	}
	return false
}

func allowedBrowserOrigins() []string {
	origins := []string{
		"http://127.0.0.1:5173",
		"http://localhost:5173",
		"http://127.0.0.1:15173",
		"http://localhost:15173",
		"http://127.0.0.1:3000",
		"http://localhost:3000",
		"http://127.0.0.1:13000",
		"http://localhost:13000",
		"http://127.0.0.1:8080",
		"http://localhost:8080",
	}
	for _, name := range []string{"FRONTEND_URL", "REACT_DEV_URL", "FLUTTER_WEB_URL", "FLUTTER_URL", "BROWSER_URL", "CORS_ALLOWED_ORIGINS"} {
		for _, value := range splitComma(envOrDefault(name, "")) {
			value = strings.TrimRight(strings.TrimSpace(value), "/")
			if value != "" {
				origins = append(origins, value)
			}
		}
	}
	return origins
}

func initTokenProvider() *authcfg.TokenProvider {
	algorithm := authcfg.Algorithm(envOrDefault("JWT_ALGORITHM", string(authcfg.AlgorithmHS256)))
	expirationSeconds := envIntOrDefault("JWT_ACCESS_EXPIRATION", 86400)

	var mlDsaRing *authcfg.MlDsaKeyRing
	if algorithm == authcfg.AlgorithmMLDSA65 {
		ring, err := authcfg.NewMlDsaKeyRingWithPolicy(
			envOrDefault("ML_DSA_ACTIVE_KID", ""),
			loadMlDsaKeysFromEnv(),
			envOrDefault("ML_DSA_PUBLIC_KEY", ""),
			envOrDefault("ML_DSA_PRIVATE_KEY", ""),
			requirePersistentPQC(),
		)
		if err != nil {
			log.Fatalf("failed to initialize ML-DSA key ring: %v", err)
		}
		mlDsaRing = ring
	}

	provider, err := authcfg.NewTokenProvider(authcfg.TokenProviderConfig{
		RequirePersistentKeys: requirePersistentPQC(),
		Base64Secret:          base64JwtSecret(),
		Algorithm:             algorithm,
		AccessTokenExpiration: time.Duration(expirationSeconds) * time.Second,
		MlDsaKeyRing:          mlDsaRing,
		MlDsaRotationEnabled:  envOrDefault("ML_DSA_ROTATION_ENABLED", "false") == "true",
		MlDsaRotationInterval: envDurationOrDefault("ML_DSA_ROTATION_INTERVAL", 168*time.Hour),
		MlDsaRetention:        envDurationOrDefault("ML_DSA_ROTATION_RETENTION", 24*time.Hour),
	})
	if err != nil {
		log.Fatalf("failed to initialize token provider: %v", err)
	}
	return provider
}

// base64JwtSecret 读取 JWT_SECRET 并保证返回 base64（历史行为：非 base64 则编码）。
func base64JwtSecret() string {
	secret := envOrDefault("JWT_SECRET", "final-assignment-dev-secret")
	if _, err := base64.StdEncoding.DecodeString(secret); err != nil {
		return base64.StdEncoding.EncodeToString([]byte(secret))
	}
	return secret
}

// loadMlDsaKeysFromEnv 从 ML_DSA_KEYS 环境变量解析版本化密钥环。
// 格式：kid1:pubB64:privB64,kid2:pubB64:privB64,...（privB64 可空）。
func loadMlDsaKeysFromEnv() []authcfg.KeyConfig {
	keys, err := authcfg.ParseMlDsaKeys(envOrDefault("ML_DSA_KEYS", ""))
	if err != nil {
		log.Fatalf("invalid ML-DSA key configuration: %v", err)
	}
	return keys
}

func requirePersistentPQC() bool {
	required, err := strconv.ParseBool(envOrDefault("PQC_REQUIRE_PERSISTENT_KEYS", "false"))
	if err != nil {
		log.Fatal("PQC_REQUIRE_PERSISTENT_KEYS must be a boolean")
	}
	return required
}

func splitComma(s string) []string {
	var out []string
	start := 0
	for i := 0; i < len(s); i++ {
		if s[i] == ',' {
			if seg := strings.TrimSpace(s[start:i]); seg != "" {
				out = append(out, seg)
			}
			start = i + 1
		}
	}
	if seg := strings.TrimSpace(s[start:]); seg != "" {
		out = append(out, seg)
	}
	return out
}

func splitColon(s string) []string {
	var out []string
	start := 0
	for i := 0; i < len(s); i++ {
		if s[i] == ':' {
			out = append(out, s[start:i])
			start = i + 1
		}
	}
	out = append(out, s[start:])
	return out
}

func optionalPrincipal(provider *authcfg.TokenProvider, blacklist *authsvc.TokenBlacklistService, accounts ...*repo.AuthAccountRepo) gin.HandlerFunc {
	return func(c *gin.Context) {
		_, _ = attachPrincipal(c, provider, blacklist, accounts...)
		c.Next()
	}
}

func requiredPrincipal(provider *authcfg.TokenProvider, blacklist *authsvc.TokenBlacklistService, accounts ...*repo.AuthAccountRepo) gin.HandlerFunc {
	return func(c *gin.Context) {
		if ok, err := attachPrincipal(c, provider, blacklist, accounts...); !ok {
			status := http.StatusUnauthorized
			message := "unauthorized"
			if errors.Is(err, authsvc.ErrRedisUnavailable) || errors.Is(err, authsvc.ErrDependencyUnavailable) {
				reliability.NoteDependencyTimeout()
				c.Header("Retry-After", "1")
				c.AbortWithStatusJSON(http.StatusServiceUnavailable, gin.H{"errorCode": "DEPENDENCY_TIMEOUT"})
				return
			}
			if err != nil {
				message = err.Error()
			}
			c.AbortWithStatusJSON(status, gin.H{"error": message})
			return
		}
		c.Next()
	}
}

func accessPolicy() gin.HandlerFunc {
	return handler.AccessPolicy()
}

func attachPrincipal(c *gin.Context, provider *authcfg.TokenProvider, blacklist *authsvc.TokenBlacklistService, accounts ...*repo.AuthAccountRepo) (bool, error) {
	token := authorizationToken(c.GetHeader("Authorization"))
	if token == "" {
		return false, nil
	}
	// 登出即将 access token 加入黑名单，校验前先拒绝已撤销的 token，对齐 Spring/Quarkus 的 JwtAuthenticationFilter。
	if blacklist != nil {
		switch reliability.DecideAccess(c.Request.Method, c.Request.URL.Path, blacklist.Inspect(token)) {
		case reliability.Deny:
			return false, nil
		case reliability.Shed:
			return false, authsvc.ErrRedisUnavailable
		}
	}
	if !provider.ValidateToken(token) {
		return false, nil
	}
	username, err := provider.GetUsernameFromToken(token)
	if err != nil {
		return false, err
	}
	roles, err := provider.ExtractRoles(token)
	if err != nil {
		return false, err
	}
	if len(accounts) > 0 {
		id, err := provider.GetAccountIDFromToken(token)
		if err != nil {
			return false, err
		}
		user, err := accounts[0].FindByID(id)
		if errors.Is(err, gorm.ErrRecordNotFound) {
			return false, authsvc.ErrInvalidCredentials
		}
		if err != nil {
			return false, fmt.Errorf("%w: %w", authsvc.ErrDependencyUnavailable, err)
		}
		if !authsvc.IsActiveUser(user.Status) {
			return false, authsvc.ErrAccountDisabled
		}
		roles, err = accounts[0].Roles(id)
		if err != nil {
			return false, fmt.Errorf("%w: %w", authsvc.ErrDependencyUnavailable, err)
		}
		username = user.Username
		c.Set("authUserID", id)
	}
	c.Set("username", username)
	c.Set("roles", roles)
	normalized := normalizeRoles(roles)
	c.Set("normalizedRoles", normalized)
	if len(normalized) > 0 {
		c.Set("role", normalized[0])
	}
	return true, nil
}

func authorizationToken(header string) string {
	header = strings.TrimSpace(header)
	if !strings.HasPrefix(header, "Bearer ") {
		return ""
	}
	return strings.TrimSpace(strings.TrimPrefix(header, "Bearer "))
}

func normalizeRoles(roles []string) []string {
	normalized := make([]string, 0, len(roles))
	for _, role := range roles {
		role = strings.TrimSpace(strings.TrimPrefix(role, "ROLE_"))
		if role != "" {
			normalized = append(normalized, role)
		}
	}
	return normalized
}

func envOrDefault(name string, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		return value
	}
	return fallback
}

// envIntOrDefault 读取环境变量为整数，缺省返回 fallback。
func envIntOrDefault(name string, fallback int) int {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		if n, err := strconv.Atoi(value); err == nil {
			return n
		}
	}
	return fallback
}

// envInt64OrDefault 读取环境变量为 int64，缺省返回 fallback。
func envInt64OrDefault(name string, fallback int64) int64 {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		if n, err := strconv.ParseInt(value, 10, 64); err == nil {
			return n
		}
	}
	return fallback
}

// envDurationOrDefault 读取环境变量为时长（支持 "168h"、"30m"、"60s" 等），缺省返回 fallback。
func envDurationOrDefault(name string, fallback time.Duration) time.Duration {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		if d, err := time.ParseDuration(value); err == nil {
			return d
		}
	}
	return fallback
}

// ragQueryHandler 处理 RAG 查询请求
//
// 检索身份只来自服务端鉴权结果：请求体里的 roles / userId / department 不参与判定。
func ragQueryHandler(runtime *gozerorag.Runtime) gin.HandlerFunc {
	return func(c *gin.Context) {
		var request ragsvc.RagQueryRequest
		if err := c.ShouldBindJSON(&request); err != nil {
			c.JSON(http.StatusBadRequest, gin.H{
				"success": false,
				"error":   "Invalid request format: " + err.Error(),
			})
			return
		}

		if runtime == nil || !runtime.Enabled || runtime.Query == nil {
			c.JSON(http.StatusOK, ragsvc.RagQueryResponse{
				Results: []ragsvc.RagRetrievalResult{},
			})
			return
		}

		result, err := runtime.Query.Query(c.Request.Context(), request, ragAccessContext(c))
		if err != nil {
			c.JSON(http.StatusInternalServerError, gin.H{
				"success": false,
				"error":   err.Error(),
			})
			return
		}

		c.JSON(http.StatusOK, result)
	}
}

// ragAccessContext 从 gin 上下文里的鉴权结果构造检索身份。
func ragAccessContext(c *gin.Context) ragsvc.RagAccessContext {
	usernameValue, _ := c.Get("username")
	rolesValue, _ := c.Get("normalizedRoles")
	username, _ := usernameValue.(string)
	roles, _ := rolesValue.([]string)
	if _, exists := c.Get("authUserID"); exists {
		return ragsvc.NewAccountRagAccessContext(c.GetUint64("authUserID"), roles)
	}
	return ragsvc.NewRagAccessContext(username, roles)
}
