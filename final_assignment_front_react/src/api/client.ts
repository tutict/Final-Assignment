import axios, { type AxiosInstance, type InternalAxiosRequestConfig } from 'axios';
import { captureSession, clearTokens, isCurrentSession } from '../auth/tokens';

export const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080';

type AuthCallbacks = {
  onLogout?: () => void;
  onNavigate?: (path: string) => void;
};

let logoutCallback: (() => void) | null = null;
let navigateCallback: ((path: string) => void) | null = null;

export const api: AxiosInstance = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json; charset=utf-8',
  },
  timeout: 15000,
});

export function setAuthCallbacks({ onLogout, onNavigate }: AuthCallbacks = {}): void {
  logoutCallback = typeof onLogout === 'function' ? onLogout : null;
  navigateCallback = typeof onNavigate === 'function' ? onNavigate : null;
}

export function clearStoredAuth(): void {
  clearTokens();
}

type SessionRequest = InternalAxiosRequestConfig & { _retry?: boolean; _sessionId?: string | null };
function sessionChangedError(): Error {
  return Object.assign(new Error('账号已切换，请重新操作'), { code: 'SESSION_CHANGED' });
}

export function setAuthToken(token: string | null): void {
  if (token) {
    api.defaults.headers.common.Authorization = `Bearer ${token}`;
  } else {
    delete api.defaults.headers.common.Authorization;
  }
}

api.interceptors.request.use((config) => {
  const request = config as SessionRequest;
  if (!Object.prototype.hasOwnProperty.call(request, '_sessionId')) request._sessionId = captureSession().id;
  if (!isCurrentSession(request._sessionId ?? null)) throw sessionChangedError();
  // localStorage 是令牌唯一真源：刷新令牌后必须覆盖 axios 默认头里的旧值。
  const stored = localStorage.getItem('authToken');
  if (stored) {
    config.headers.Authorization = `Bearer ${stored}`;
  } else {
    delete config.headers.Authorization;
  }
  return config;
});

// ---- 刷新令牌 single-flight 钩子（由 AuthContext 注入，避免循环依赖） ----
let refreshHook: (() => Promise<'success' | 'rejected' | 'transientFailure'>) | null = null;

export function setRefreshHook(
  hook: (() => Promise<'success' | 'rejected' | 'transientFailure'>) | null
): void {
  refreshHook = hook;
}

const PUBLIC_AUTH_PATHS = new Set(['/api/auth/login', '/api/auth/register', '/api/auth/refresh', '/api/auth/logout']);

api.interceptors.response.use(
  (response) => {
    if (!isCurrentSession((response.config as SessionRequest)._sessionId ?? null)) throw sessionChangedError();
    return response;
  },
  async (error) => {
    const status = error?.response?.status;
    const original = error?.config as SessionRequest | undefined;
    if (!original) return Promise.reject(error);
    if (!isCurrentSession(original._sessionId ?? null)) return Promise.reject(sessionChangedError());
    const path = (original.url || '').split('?')[0];
    // Credential endpoint failures are classified by their owning auth operation.
    if (PUBLIC_AUTH_PATHS.has(path)) return Promise.reject(error);

    // 401 时尝试一次刷新续期（对齐 Flutter AuthService），刷新端点自身的 401 不重试
    if (
      status === 401 &&
      original &&
      !original._retry &&
      refreshHook
    ) {
      original._retry = true;
      let outcome: 'success' | 'rejected' | 'transientFailure';
      try {
        outcome = await refreshHook();
      } catch {
        outcome = 'transientFailure';
      }
      if (!isCurrentSession(original._sessionId ?? null)) return Promise.reject(error);
      if (outcome === 'success') {
        const stored = localStorage.getItem('authToken');
        if (stored) {
          original.headers.Authorization = `Bearer ${stored}`;
        }
        return api.request(original);
      }
      if (outcome === 'transientFailure') {
        // 网络抖动/5xx 不得销毁会话；保留令牌，让用户稍后重试。
        return Promise.reject(
          Object.assign(error, {
            isTransientAuthFailure: true,
            message: '登录状态续期失败，请检查网络后重试',
          })
        );
      }
    }

    if (status === 401) {
      clearStoredAuth();
      setAuthToken(null);
      logoutCallback?.();
      navigateCallback?.('/login');
      return Promise.reject(error);
    }

    if (status === 403) {
      return Promise.reject(Object.assign(error, { isForbidden: true }));
    }

    return Promise.reject(error);
  }
);

export function generateIdempotencyKey(): string {
  if (crypto?.randomUUID) {
    return crypto.randomUUID();
  }
  return `${Date.now()}-${Math.random().toString(16).slice(2)}`;
}
