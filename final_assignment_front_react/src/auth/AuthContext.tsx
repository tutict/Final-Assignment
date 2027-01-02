import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import { jwtDecode } from 'jwt-decode';
import { useNavigate } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { login as loginApi, register as registerApi, logoutRefresh } from '../api/auth';
import { getCurrentProfile } from '../api/profile';
import {
  setAuthCallbacks,
  setAuthToken,
  setRefreshHook,
} from '../api/client';
import { ROLES, primaryRoleForRoles } from '../constants/roles';
import { getLoginErrorMessage } from '../utils/loginErrors';
import {
  clearTokens,
  beginSession,
  captureSession,
  getRefreshToken,
  isCurrentSession,
  onSessionChanged,
  updateSessionTokens,
} from './tokens';
import { onAccessTokenRefreshed, refreshSession } from './refreshSession';

export interface AuthState {
  sessionId?: string | null;
  token: string;
  roles: string[];
  userRole: string;
  userName: string;
  userEmail: string;
  driverName: string;
  userId: string;
  driverId: string;
}

interface AuthContextValue {
  auth: AuthState | null;
  loading: boolean;
  login: (username: string, password: string) => Promise<{ ok: boolean; message?: string }>;
  register: (payload: {
    username: string;
    password: string;
    role?: string;
  }) => Promise<{ ok: boolean; message?: string }>;
  logout: () => Promise<void>;
  isAuthenticated: boolean;
  roles: string[];
  userRole: string;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function parseRoles(raw: unknown): string[] {
  if (!raw) return [];
  if (Array.isArray(raw)) {
    return raw.map((role) => String(role).trim().toUpperCase()).filter(Boolean);
  }
  if (typeof raw === 'string') {
    return raw.split(',').map((role) => role.trim().toUpperCase()).filter(Boolean);
  }
  return [];
}

function extractRoles(token: string): string[] {
  try {
    const decoded = jwtDecode<Record<string, unknown>>(token);
    return parseRoles(decoded.roles || decoded.authorities || decoded.role);
  } catch {
    return [];
  }
}

function readableName(value: unknown): string {
  const text = value == null ? "" : String(value).trim();
  if (!text || /^\?+$/.test(text)) return "";
  return text;
}

function loadStoredAuth(): AuthState | null {
  const session = captureSession();
  const token = session.accessToken;
  if (!token) return null;
  const roles = extractRoles(token).map((role) => role.replace(/^ROLE_/, ''));
  return {
    sessionId: session.id,
    token,
    roles,
    userRole: primaryRoleForRoles(roles),
    userName: localStorage.getItem('userName') || '',
    userEmail: localStorage.getItem('userEmail') || '',
    driverName: localStorage.getItem('driverName') || '',
    userId: localStorage.getItem('userId') || '',
    driverId: localStorage.getItem('driverId') || '',
  };
}

function persistProfileFields(values: {
  userRole: string;
  userName: string;
  userEmail: string;
  driverName?: string;
  userId?: string;
  driverId?: string;
}): void {
  localStorage.setItem('userRole', values.userRole);
  localStorage.setItem('userName', values.userName);
  localStorage.setItem('userEmail', values.userEmail);
  if (values.driverName) localStorage.setItem('driverName', values.driverName);
  else localStorage.removeItem('driverName');
  if (values.userId) localStorage.setItem('userId', values.userId);
  else localStorage.removeItem('userId');
  if (values.driverId) localStorage.setItem('driverId', values.driverId);
  else localStorage.removeItem('driverId');
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [auth, setAuth] = useState<AuthState | null>(() => loadStoredAuth());
  const [loading, setLoading] = useState(false);
  const sessionIdRef = useRef(captureSession().id);

  useEffect(() => onSessionChanged(session => {
    sessionIdRef.current = session.id;
    setAuth(null);
    setLoading(false);
    queryClient.clear();
  }), [queryClient]);

  useEffect(() => {
    const storageChanged = (event: StorageEvent) => {
      if (event.key !== null && !['authSessionId', 'authToken', 'refreshToken'].includes(event.key)) return;
      const session = captureSession();
      if (session.id !== sessionIdRef.current) queryClient.clear();
      sessionIdRef.current = session.id;
      setAuth(loadStoredAuth());
    };
    window.addEventListener('storage', storageChanged);
    return () => window.removeEventListener('storage', storageChanged);
  }, [queryClient]);

  useEffect(() => {
    setAuthCallbacks({
      onLogout: () => {
        setAuth(null);
      },
      onNavigate: (path) => navigate(path, { replace: true }),
    });
    setRefreshHook(refreshSession);
    return () => {
      setAuthCallbacks();
      setRefreshHook(null);
    };
  }, [navigate, queryClient]);

  // 刷新成功后同步 React 状态：axios 默认头、WebSocket ticket 与角色都依赖它。
  useEffect(
    () =>
      onAccessTokenRefreshed((nextToken) => {
        const nextRoles = extractRoles(nextToken).map((role) => role.replace(/^ROLE_/, ''));
        setAuth((current) => {
          if (!current) return current;
          return {
            ...current,
            token: nextToken,
            roles: nextRoles,
            userRole: primaryRoleForRoles(nextRoles),
          };
        });
      }),
    []
  );

  useEffect(() => {
    if (auth?.token) {
      setAuthToken(auth.token);
    } else {
      setAuthToken(null);
    }
  }, [auth?.token]);

  useEffect(() => {
    if (!auth?.token) return;
    let cancelled = false;
    getCurrentProfile()
      .then((profile) => {
        if (cancelled) return;
        setAuth((current) => {
          if (!current?.token) return current;
          const userId = profile.authUserId != null ? String(profile.authUserId) : current.userId;
          const driverId = profile.driverId != null ? String(profile.driverId) : '';
          const next = {
            ...current,
            userId,
            driverId,
            userName: readableName(profile.displayName) || profile.username || current.userName,
            userEmail: profile.email || current.userEmail,
            driverName: readableName(profile.driverName),
          };
          persistProfileFields({
            userRole: next.userRole,
            userName: next.userName,
            userEmail: next.userEmail,
            driverName: next.driverName,
            userId: next.userId,
            driverId: next.driverId,
          });
          return next;
        });
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [auth?.token]);

  const login = useCallback(async (username: string, password: string) => {
    const session = beginSession();
    setLoading(true);
    try {
      const result = await loginApi({ username, password });
      if (!isCurrentSession(session.id)) return { ok: false, message: '登录操作已被新的会话替代' };
      const token = result?.jwtToken || result?.accessToken;
      if (!token) {
        throw new Error(result?.message || result?.error || '登录失败');
      }
      const user = result?.user;
      const refreshToken = result?.refreshToken;
      updateSessionTokens(session.id, token, typeof refreshToken === 'string' ? refreshToken : null);
      setAuthToken(token);

      let profile: Awaited<ReturnType<typeof getCurrentProfile>> | null = null;
      try {
        profile = await getCurrentProfile();
      } catch {
        profile = null;
      }

      const currentSession = captureSession();
      if (currentSession.id !== session.id || !currentSession.accessToken) return { ok: false, message: '登录操作已被新的会话替代' };
      const currentToken = currentSession.accessToken;
      const normalizedRoles = extractRoles(currentToken).map(role => role.replace(/^ROLE_/, ''));
      const userRole = primaryRoleForRoles(normalizedRoles);

      const accountName = result?.username || profile?.username || username;
      const resolvedName =
        readableName(profile?.displayName) ||
        readableName(result?.displayName) ||
        readableName(user?.name) ||
        readableName(user?.realName) ||
        accountName.split('@')[0];
      const resolvedEmail = profile?.email || user?.email || (username.includes('@') ? username : '');
      const userId = String(profile?.authUserId ?? result?.authUserId ?? user?.userId ?? '');
      const driverIdValue = profile?.driverId ?? result?.driverId ?? user?.driverId;
      const driverId = driverIdValue != null && driverIdValue !== '' ? String(driverIdValue) : '';
      const driverName =
        readableName(profile?.driverName) || readableName(result?.driverName) || readableName(user?.driverName);

      persistProfileFields({
        userRole,
        userName: resolvedName,
        userEmail: resolvedEmail,
        driverName,
        userId,
        driverId,
      });

      setAuth({
        sessionId: session.id,
        token: currentToken,
        roles: normalizedRoles,
        userRole,
        userName: resolvedName,
        userEmail: resolvedEmail,
        driverName,
        userId,
        driverId,
      });
      return { ok: true };
    } catch (error) {
      if (isCurrentSession(session.id)) clearTokens(session.id);
      return { ok: false, message: getLoginErrorMessage(error) };
    } finally {
      // A late completion must not clear a newer login's loading state.
      if (isCurrentSession(session.id)) setLoading(false);
    }
  }, []);

  const register = useCallback(
    async (payload: { username: string; password: string; role?: string }) => {
      setLoading(true);
      try {
        const result = await registerApi({
          username: payload.username,
          password: payload.password,
          role: payload.role || ROLES.USER,
          idempotencyKey: crypto?.randomUUID ? crypto.randomUUID() : undefined,
        });
        if (result?.status !== 'CREATED') {
          throw new Error(result?.error || '注册失败');
        }
        return { ok: true };
      } catch (error) {
        const message =
          (error as { response?: { data?: { error?: string } }; message?: string })?.response?.data
            ?.error ||
          (error as { message?: string })?.message ||
          '注册失败';
        return { ok: false, message };
      } finally {
        setLoading(false);
      }
    },
    []
  );

  const logout = useCallback(async () => {
    const refreshToken = getRefreshToken();
    // 先清本地会话，服务端吊销是尽力而为，不能阻塞登出。
    clearTokens();
    setAuthToken(null);
    void logoutRefresh(refreshToken);
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      auth,
      loading,
      login,
      register,
      logout,
      isAuthenticated: Boolean(auth?.token),
      roles: auth?.roles || [],
      userRole: auth?.userRole || ROLES.USER,
    }),
    [auth, loading, login, register, logout]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}
