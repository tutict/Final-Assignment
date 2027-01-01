package auth

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"final_assignment_backend_go/project/internal/repo"
	"final_assignment_backend_go/project/internal/service/shared"
	"fmt"
	"strings"
	"sync"
	"time"

	authcfg "final_assignment_backend_go/project/configs/auth"
	"final_assignment_backend_go/project/internal/domain"

	"golang.org/x/crypto/bcrypt"
	"gorm.io/gorm"
)

type LoginRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

type RegisterRequest struct {
	Username      string `json:"username"`
	Password      string `json:"password"`
	ContactNumber string `json:"contactNumber"`
	Email         string `json:"email"`
}

const RegisterStatusCreated = "CREATED"

type AuthWsService struct {
	users             *repo.AuthAccountRepo
	tokenProvider     *authcfg.TokenProvider
	refreshTokens     *RefreshTokenService
	blacklist         *TokenBlacklistService
	loginGuard        sync.Mutex
	failedAttempts    map[string]int
	lockedUntilByUser map[string]time.Time
	lastFailedAt      map[string]time.Time
}

func NewAuthWsService(users *repo.AuthAccountRepo, tokenProvider *authcfg.TokenProvider) *AuthWsService {
	return &AuthWsService{
		users:             users,
		tokenProvider:     tokenProvider,
		failedAttempts:    map[string]int{},
		lockedUntilByUser: map[string]time.Time{},
		lastFailedAt:      map[string]time.Time{},
	}
}

func (s *AuthWsService) SetRefreshTokenService(r *RefreshTokenService) { s.refreshTokens = r }

// SetTokenBlacklistService 注入 access token 黑名单服务（可选；未注入时 Logout 不撤销）。

func (s *AuthWsService) SetTokenBlacklistService(b *TokenBlacklistService) { s.blacklist = b }

func (s *AuthWsService) lookupAuthAccount(username string) (*repo.AuthAccount, error) {
	return s.users.FindByUsername(username)
}
func (s *AuthWsService) lookupAuthAccountByID(id uint64) (*repo.AuthAccount, error) {
	return s.users.FindByID(id)
}
func (s *AuthWsService) requesterAccount(username string, accountIDs ...uint64) (*repo.AuthAccount, error) {
	if len(accountIDs) > 0 {
		if accountIDs[0] == 0 {
			return nil, ErrInvalidCredentials
		}
		return s.lookupAuthAccountByID(accountIDs[0])
	}
	return s.lookupAuthAccount(username)
}

func (s *AuthWsService) ValidateAccount(id uint64) error {
	user, err := s.lookupAuthAccountByID(id)
	if err != nil {
		return err
	}
	if !isActiveUser(user.Status) {
		return ErrAccountDisabled
	}
	return nil
}
func (s *AuthWsService) lookupAuthRoles(account *repo.AuthAccount) ([]string, error) {
	return s.users.Roles(account.UserID)
}
func (s *AuthWsService) Login(req LoginRequest) (map[string]interface{}, error) {
	username := strings.TrimSpace(req.Username)
	if err := s.rejectIfLocked(username); err != nil {
		return nil, err
	}
	user, err := s.lookupAuthAccount(req.Username)
	if err != nil {
		if !errors.Is(err, gorm.ErrRecordNotFound) {
			return nil, fmt.Errorf("%w: %w", ErrDependencyUnavailable, err)
		}
		s.recordFailedLogin(username)
		return nil, ErrInvalidCredentials
	}
	if !passwordMatches(user.Password, req.Password) {
		s.recordFailedLogin(username)
		return nil, ErrInvalidCredentials
	}
	if !isActiveUser(user.Status) {
		s.recordFailedLogin(username)
		return nil, ErrAccountDisabled
	}
	roles, err := s.lookupAuthRoles(user)
	if err != nil {
		return nil, err
	}
	token, err := s.tokenProvider.CreateToken(user.Username, strings.Join(roles, ","), user.UserID)
	if err != nil {
		return nil, err
	}
	driverID, driverName := s.lookupDriverProfile(user.UserID)
	result := map[string]interface{}{
		"jwtToken":    token,
		"accessToken": token,
		"tokenType":   "Bearer",
		"expiresIn":   s.tokenProvider.GetAccessTokenExpirationSeconds(),
		"username":    user.Username,
		"roles":       roles,
		"driverId":    driverID,
		"driverName":  driverName,
	}
	// 若注入了刷新令牌服务，则签发独立的 refresh token（与 Spring/Quarkus 对齐）。
	// 签发失败不应静默吞掉：否则客户端拿到无 refreshToken 的 200，无法区分"未启用 refresh"与
	// "签发失败"，access token 过期后只能被迫重登。Spring/Quarkus 的 Login 不 try/catch，失败即 500。
	if s.refreshTokens != nil {
		refresh, rerr := s.refreshTokens.CreateRefreshToken(user.UserID)
		if rerr != nil {
			return nil, fmt.Errorf("issue refresh token: %w", rerr)
		}
		result["refreshToken"] = refresh
		result["refreshTokenExpiresIn"] = s.refreshTokens.GetRefreshTokenExpirationSeconds()
	}
	s.clearFailedLogin(username)
	return result, nil
}

func (s *AuthWsService) Refresh(token string) (map[string]interface{}, error) {
	// 优先走持久化 refresh token 流程（与 Spring/Quarkus 对齐）：
	// 用原始 refresh token 换取新的 access token，并轮换 refresh token（旧的即刻失效）。
	if s.refreshTokens != nil {
		userID, err := s.refreshTokens.ValidateRefreshToken(token)
		if err != nil {
			return nil, err
		}
		user, uerr := s.lookupAuthAccountByID(userID)
		if uerr != nil {
			if errors.Is(uerr, gorm.ErrRecordNotFound) {
				return nil, ErrInvalidCredentials
			}
			return nil, uerr
		}
		if !isActiveUser(user.Status) {
			return nil, ErrAccountDisabled
		}
		roles, err := s.lookupAuthRoles(user)
		if err != nil {
			return nil, err
		}
		newAccess, err := s.tokenProvider.CreateToken(user.Username, strings.Join(roles, ","), user.UserID)
		if err != nil {
			return nil, err
		}
		newRefresh, err := s.refreshTokens.RotateRefreshToken(userID, token)
		if err != nil {
			return nil, err
		}
		return map[string]interface{}{
			"jwtToken":              newAccess,
			"accessToken":           newAccess,
			"refreshToken":          newRefresh,
			"tokenType":             "Bearer",
			"expiresIn":             s.tokenProvider.GetAccessTokenExpirationSeconds(),
			"refreshTokenExpiresIn": s.refreshTokens.GetRefreshTokenExpirationSeconds(),
			"username":              user.Username,
			"roles":                 roles,
		}, nil
	}

	// 退化路径：未注入刷新令牌服务时，把传入的 access token 当 refresh token 重签（历史行为）。
	accountID, err := s.tokenProvider.GetAccountIDFromToken(token)
	if err != nil {
		return nil, err
	}
	user, err := s.lookupAuthAccountByID(accountID)
	if err != nil {
		return nil, err
	}
	if !isActiveUser(user.Status) {
		return nil, ErrAccountDisabled
	}
	roles, err := s.lookupAuthRoles(user)
	if err != nil {
		return nil, err
	}
	for i, role := range roles {
		roles[i] = strings.TrimPrefix(role, "ROLE_")
	}
	newToken, err := s.tokenProvider.CreateToken(user.Username, strings.Join(roles, ","), user.UserID)
	if err != nil {
		return nil, err
	}
	return map[string]interface{}{"jwtToken": newToken, "username": user.Username, "roles": roles}, nil
}

// Logout 登出：撤销该用户所有 refresh token，并把当前 access token 加入黑名单直至其自然过期。
// 未注入对应服务时静默降级（与历史行为一致）。

func (s *AuthWsService) Logout(username, bearerToken string, accountIDs ...uint64) error {
	if username == "" {
		return ErrInvalidCredentials
	}
	var failures []error
	if s.blacklist != nil {
		if raw := extractBearer(bearerToken); raw != "" {
			if err := s.blacklist.Blacklist(raw, s.tokenProvider.GetExpirationMs(raw)); err != nil {
				failures = append(failures, fmt.Errorf("%w: %w", ErrDependencyUnavailable, err))
			}
		}
	}
	user, err := s.requesterAccount(username, accountIDs...)
	if err != nil {
		if errors.Is(err, gorm.ErrRecordNotFound) {
			failures = append(failures, ErrInvalidCredentials)
		} else {
			failures = append(failures, fmt.Errorf("%w: %w", ErrDependencyUnavailable, err))
		}
	} else if s.refreshTokens != nil {
		if err := s.refreshTokens.RevokeUserTokens(user.UserID); err != nil {
			failures = append(failures, fmt.Errorf("%w: %w", ErrDependencyUnavailable, err))
		}
	}
	return errors.Join(failures...)
}

// GetCurrentUserProfile 返回当前登录用户的档案（身份 + 角色 + 绑定的驾驶员）。

func (s *AuthWsService) GetCurrentUserProfile(username string, accountIDs ...uint64) (map[string]interface{}, error) {
	if strings.TrimSpace(username) == "" {
		return nil, errors.New("user not found")
	}
	user, err := s.requesterAccount(username, accountIDs...)
	if err != nil {
		return nil, errors.New("user not found: " + username)
	}
	roles, err := s.lookupAuthRoles(user)
	if err != nil {
		return nil, err
	}
	displayName := user.Username
	driverID, driverName := s.lookupDriverProfile(user.UserID)
	return map[string]interface{}{
		"authUserId":  user.UserID,
		"username":    user.Username,
		"displayName": displayName,
		"email":       user.Email,
		"phoneNumber": maskPhone(user.ContactNumber),
		"roles":       roles,
		"driverId":    driverID,
		"driverName":  driverName,
	}, nil
}

func (s *AuthWsService) lookupDriverProfile(userID uint64) (any, any) {
	id, name, err := s.users.DriverProfile(userID)
	if err != nil {
		return nil, nil
	}
	return id, name
}
func extractBearer(header string) string {
	header = strings.TrimSpace(header)
	if !strings.HasPrefix(header, "Bearer ") {
		return ""
	}
	return strings.TrimSpace(strings.TrimPrefix(header, "Bearer "))
}

func maskPhone(phone string) string {
	phone = strings.TrimSpace(phone)
	if phone == "" {
		return phone
	}
	if len(phone) < 7 {
		return string(phone[0]) + "****"
	}
	return phone[:3] + "****" + phone[len(phone)-4:]
}

func (s *AuthWsService) RegisterUser(req RegisterRequest) (string, error) {
	if strings.TrimSpace(req.Username) == "" || strings.TrimSpace(req.Password) == "" {
		return "", errors.New("username and password are required")
	}
	if err := shared.ValidateNewPassword(req.Password); err != nil {
		return "", err
	}
	username := strings.TrimSpace(req.Username)
	exists, err := s.users.UsernameExists(username)
	if err != nil {
		return "", err
	}
	if exists {
		return "", errors.New("username already exists")
	}
	hashed, err := shared.HashPassword(req.Password)
	if err != nil {
		return "", err
	}
	now := time.Now()
	user := &domain.UserManagement{
		Username:      username,
		Password:      hashed,
		ContactNumber: req.ContactNumber,
		Email:         req.Email,
		Status:        "Active",
		CreatedTime:   shared.TimePtr(now),
		ModifiedTime:  shared.TimePtr(now),
	}
	if err := s.users.Register(user); err != nil {
		return "", err
	}
	return RegisterStatusCreated, nil
}

func (s *AuthWsService) GetAllUsers() ([]domain.UserManagement, error) {
	return s.users.List()
}

func passwordMatches(stored string, candidate string) bool {
	if stored == "" {
		return false
	}
	if strings.HasPrefix(stored, "$2") {
		return bcrypt.CompareHashAndPassword([]byte(stored), []byte(candidate)) == nil
	}
	return stored == candidate
}

func isActiveUser(status string) bool { return IsActiveUser(status) }

func IsActiveUser(status string) bool {
	if status == "" {
		return true
	}
	normalized := strings.ToUpper(strings.TrimSpace(status))
	return normalized == "ACTIVE" || normalized == "ENABLED" || normalized == "NORMAL"
}

func (s *AuthWsService) rejectIfLocked(username string) error {
	s.loginGuard.Lock()
	defer s.loginGuard.Unlock()
	key := loginStateKey(username)
	now := time.Now()
	for name, stamp := range s.lastFailedAt {
		if now.Sub(stamp) >= 15*time.Minute && !now.Before(s.lockedUntilByUser[name]) {
			delete(s.failedAttempts, name)
			delete(s.lockedUntilByUser, name)
			delete(s.lastFailedAt, name)
		}
	}
	if _, exists := s.failedAttempts[key]; !exists && len(s.failedAttempts) >= 4096 {
		return ErrDependencyUnavailable
	}
	until := s.lockedUntilByUser[key]
	if until.IsZero() || time.Now().After(until) {
		return nil
	}
	return ErrAccountLocked
}

func (s *AuthWsService) recordFailedLogin(username string) {
	s.loginGuard.Lock()
	defer s.loginGuard.Unlock()
	username = loginStateKey(username)
	if _, exists := s.failedAttempts[username]; !exists && len(s.failedAttempts) >= 4096 {
		return
	}
	s.lastFailedAt[username] = time.Now()
	s.failedAttempts[username]++
	if s.failedAttempts[username] >= 5 {
		s.lockedUntilByUser[username] = time.Now().Add(15 * time.Minute)
	}
}

func (s *AuthWsService) clearFailedLogin(username string) {
	s.loginGuard.Lock()
	defer s.loginGuard.Unlock()
	username = loginStateKey(username)
	delete(s.failedAttempts, username)
	delete(s.lockedUntilByUser, username)
	delete(s.lastFailedAt, username)
}

func loginStateKey(username string) string {
	sum := sha256.Sum256([]byte(strings.ToLower(strings.TrimSpace(username))))
	return hex.EncodeToString(sum[:])
}

// AuthService is the canonical auth application service name.
type AuthService = AuthWsService

func NewAuthService(users *repo.AuthAccountRepo, tokenProvider *authcfg.TokenProvider) *AuthWsService {
	return NewAuthWsService(users, tokenProvider)
}
