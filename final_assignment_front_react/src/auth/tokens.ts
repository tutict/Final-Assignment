/**
 * Token 持久化工具：集中管理访问令牌与刷新令牌的本地存储。
 *
 * 与 Flutter `AuthService` 对齐：登录返回 jwtToken + refreshToken，
 * 访问令牌过期前用 refreshToken 调用 /api/auth/refresh 续期，
 * 登出时调用 /api/auth/logout 在服务端吊销 refresh token。
 */

const ACCESS_KEY = 'authToken';
const REFRESH_KEY = 'refreshToken';
const SESSION_KEY = 'authSessionId';
const AUTH_KEYS = [ACCESS_KEY, REFRESH_KEY, 'userRole', 'userName', 'userEmail',
  'driverName', 'userId', 'driverId', 'token', 'user'];

export interface AuthSession {
  id: string | null;
  accessToken: string | null;
  refreshToken: string | null;
}

const sessionListeners = new Set<(session: AuthSession) => void>();

function newSessionId(): string {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

/** A local lifecycle identity; server authorization remains authoritative. */
export function captureSession(): AuthSession {
  const accessToken = getAccessToken();
  const refreshToken = getRefreshToken();
  let id = localStorage.getItem(SESSION_KEY);
  // Existing stored credentials acquire an identity once during migration.
  if (!id && (accessToken || refreshToken)) {
    id = newSessionId();
    localStorage.setItem(SESSION_KEY, id);
  }
  return { id, accessToken, refreshToken };
}

export function isCurrentSession(id: string | null): boolean {
  return captureSession().id === id;
}

function notifySessionChanged(): void {
  const session = captureSession();
  sessionListeners.forEach(listener => listener(session));
}

export function onSessionChanged(listener: (session: AuthSession) => void): () => void {
  sessionListeners.add(listener);
  return () => { sessionListeners.delete(listener); };
}

/** Starting a login invalidates prior async work, even before tokens arrive. */
export function beginSession(): AuthSession {
  AUTH_KEYS.forEach(key => localStorage.removeItem(key));
  localStorage.setItem(SESSION_KEY, newSessionId());
  notifySessionChanged();
  return captureSession();
}

/** Refresh and pending login publication preserve their owning identity. */
export function updateSessionTokens(id: string | null, accessToken: string | null, refreshToken?: string | null): boolean {
  if (id === null || !isCurrentSession(id)) return false;
  if (accessToken) localStorage.setItem(ACCESS_KEY, accessToken);
  else localStorage.removeItem(ACCESS_KEY);
  if (refreshToken) localStorage.setItem(REFRESH_KEY, refreshToken);
  else if (refreshToken === null) localStorage.removeItem(REFRESH_KEY);
  return true;
}

export function getAccessToken(): string | null {
  return localStorage.getItem(ACCESS_KEY);
}

export function getRefreshToken(): string | null {
  return localStorage.getItem(REFRESH_KEY);
}

export function setTokens(accessToken: string | null, refreshToken?: string | null): void {
  const retainedRefresh = refreshToken === undefined ? getRefreshToken() : refreshToken;
  const session = beginSession();
  updateSessionTokens(session.id, accessToken, retainedRefresh);
}

export function clearTokens(expectedId?: string | null): void {
  if (expectedId !== undefined && !isCurrentSession(expectedId)) return;
  AUTH_KEYS.forEach(key => localStorage.removeItem(key));
  localStorage.removeItem(SESSION_KEY);
  notifySessionChanged();
}

/** 解析 JWT payload（不校验签名），用于读取过期时间与角色。 */
export function decodeJwt(token: string): Record<string, unknown> | null {
  try {
    const parts = token.split('.');
    if (parts.length < 2) return null;
    const payload = parts[1];
    const json = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
    // 处理 UTF-8 中文
    const decoded = decodeURIComponent(
      json
        .split('')
        .map((c) => '%' + ('00' + c.charCodeAt(0).toString(16)).slice(-2))
        .join('')
    );
    return JSON.parse(decoded) as Record<string, unknown>;
  } catch {
    return null;
  }
}

export function getTokenExp(token: string): number | null {
  const payload = decodeJwt(token);
  const exp = payload?.exp;
  if (typeof exp === 'number') return exp * 1000;
  return null;
}
