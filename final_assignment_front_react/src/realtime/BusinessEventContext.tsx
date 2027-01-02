/**
 * 业务事件 WebSocket 监听器（React 版）。
 *
 * 对齐 Flutter `BusinessEventListener`：连接 `/eventbus/websocket`，
 * 派发 `APPEAL_STATUS_CHANGED` / `PAYMENT_STATUS_CHANGED` 事件，
 * 并在 `ASYNC_OPERATION_FAILED` 时触发回调。
 *
 * 使用 React Context + 自定义事件订阅模式，替代 Flutter 的 GetxService Stream。
 */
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
import { useAuth } from '../auth/AuthContext';
import { API_BASE_URL } from '../api/client';
import { captureSession, isCurrentSession } from '../auth/tokens';

export interface AppealStatusChange {
  appealId: number;
  newStatus: string;
  updatedAt?: string;
}

export interface PaymentStatusChange {
  paymentId: number;
  newStatus: string;
  fineId?: number;
  updatedAt?: string;
}

export type BusinessEvent =
  | { type: 'APPEAL_STATUS_CHANGED'; payload: AppealStatusChange }
  | { type: 'PAYMENT_STATUS_CHANGED'; payload: PaymentStatusChange }
  | { type: 'ASYNC_OPERATION_FAILED'; message: string };

type Listener = (event: BusinessEvent) => void;

interface BusinessEventContextValue {
  connected: boolean;
  subscribe: (listener: Listener) => () => void;
}

const BusinessEventContext = createContext<BusinessEventContextValue | null>(null);

function resolveWsBase(): string {
  const configured = import.meta.env.VITE_WS_BASE_URL;
  if (configured) return configured;
  const apiUrl = API_BASE_URL.startsWith('http')
    ? API_BASE_URL
    : typeof window !== 'undefined'
      ? window.location.origin
      : 'http://localhost:8080';
  try {
    const url = new URL(apiUrl);
    return `${url.protocol === 'https:' ? 'wss' : 'ws'}://${url.host}`;
  } catch {
    return 'ws://localhost:8080';
  }
}

const WS_BASE = resolveWsBase();
const API_ROOT = API_BASE_URL.replace(/\/+$/, '');

const RECONNECT_DELAYS = [1000, 2000, 4000, 8000, 15000];

function asInt(value: unknown): number {
  if (value === null || value === undefined) return 0;
  if (typeof value === 'number') return Math.trunc(value);
  return Number.parseInt(String(value), 10) || 0;
}

function asNullableInt(value: unknown): number | undefined {
  if (value === null || value === undefined) return undefined;
  if (typeof value === 'number') return Math.trunc(value);
  const parsed = Number.parseInt(String(value), 10);
  return Number.isNaN(parsed) ? undefined : parsed;
}

function parseEvent(raw: string): BusinessEvent | null {
  try {
    const data = JSON.parse(raw) as Record<string, unknown>;
    const type = data.type as string | undefined;
    switch (type) {
      case 'APPEAL_STATUS_CHANGED':
        return {
          type,
          payload: {
            appealId: asInt(data.appealId),
            newStatus: String(data.newStatus ?? ''),
            updatedAt: data.updatedAt ? String(data.updatedAt) : undefined,
          },
        };
      case 'PAYMENT_STATUS_CHANGED':
        return {
          type,
          payload: {
            paymentId: asInt(data.paymentId),
            fineId: asNullableInt(data.fineId),
            newStatus: String(data.newStatus ?? ''),
            updatedAt: data.updatedAt ? String(data.updatedAt) : undefined,
          },
        };
      case 'ASYNC_OPERATION_FAILED':
        return {
          type,
          message: String(data.message ?? '操作处理失败，请刷新页面确认'),
        };
      default:
        return null;
    }
  } catch {
    return null;
  }
}

function closeSocketQuietly(socket: WebSocket) {
  socket.onmessage = null;
  socket.onerror = null;

  if (socket.readyState === WebSocket.CONNECTING) {
    socket.onclose = null;
    socket.onopen = () => {
      socket.close();
    };
    return;
  }

  socket.onopen = null;
  socket.onclose = null;
  if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CLOSING) {
    socket.close();
  }
}

export function BusinessEventProvider({ children }: { children: ReactNode }) {
  const { auth } = useAuth();
  const token = auth?.token ?? null;
  const sessionId = token ? captureSession().id : null;
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const [connected, setConnected] = useState(false);
  const listenersRef = useRef<Set<Listener>>(new Set());
  const socketRef = useRef<WebSocket | null>(null);

  const notify = useCallback((event: BusinessEvent) => {
    listenersRef.current.forEach((listener) => {
      try {
        listener(event);
      } catch {
        /* 单个监听器异常不影响其他监听器 */
      }
    });
  }, []);

  useEffect(() => {
    let cancelled = false;
    let attempts = 0;
    let timer: number | null = null;
    let ticketRequest: AbortController | null = null;
    let ownedSocket: WebSocket | null = null;
    const isCurrent = () => !cancelled && sessionId !== null &&
      isCurrentSession(sessionId) && Boolean(tokenRef.current && captureSession().accessToken);

    const scheduleReconnect = () => {
      if (!isCurrent() || timer !== null || attempts >= RECONNECT_DELAYS.length) return;
      timer = window.setTimeout(() => {
        timer = null;
        if (!isCurrent()) return;
        attempts += 1;
        void connect();
      }, RECONNECT_DELAYS[attempts]);
    };

    const connect = async () => {
      if (!isCurrent() || ticketRequest || (ownedSocket && ownedSocket.readyState <= WebSocket.OPEN)) return;
      const request = new AbortController();
      ticketRequest = request;
      try {
        const response = await fetch(`${API_ROOT}/api/ws-ticket`, {
          method: 'POST',
          headers: { Authorization: 'Bearer ' + captureSession().accessToken },
          signal: request.signal,
        });
        if (!isCurrent()) return;
        if (!response.ok) { scheduleReconnect(); return; }
        const body = await response.json();
        if (!isCurrent()) return;
        const ticket = body?.data?.ticket || body?.ticket;
        if (!ticket) { scheduleReconnect(); return; }
        const socket = new WebSocket(WS_BASE + '/eventbus/websocket?ws_ticket=' + encodeURIComponent(ticket));
        ownedSocket = socket;
        socketRef.current = socket;
        const ownsConnection = () => isCurrent() && socketRef.current === socket;
        socket.onopen = () => {
          if (!ownsConnection()) return;
          attempts = 0;
          setConnected(true);
        };
        socket.onmessage = event => {
          if (!ownsConnection()) return;
          const parsed = parseEvent(typeof event.data === 'string' ? event.data : '');
          if (parsed) notify(parsed);
        };
        socket.onerror = () => { if (ownsConnection()) setConnected(false); };
        socket.onclose = () => {
          if (!ownsConnection()) return;
          ownedSocket = null;
          socketRef.current = null;
          setConnected(false);
          scheduleReconnect();
        };
      } catch {
        if (isCurrent()) scheduleReconnect();
      } finally {
        if (ticketRequest === request) ticketRequest = null;
      }
    };

    setConnected(false);
    if (sessionId) void connect();
    return () => {
      cancelled = true;
      ticketRequest?.abort();
      if (timer !== null) window.clearTimeout(timer);
      if (ownedSocket) {
        closeSocketQuietly(ownedSocket);
        if (socketRef.current === ownedSocket) socketRef.current = null;
      }
      setConnected(false);
    };
  // Refresh rotates credentials within the same retry lifecycle.
  }, [sessionId, notify]);

  const subscribe = useCallback((listener: Listener) => {
    listenersRef.current.add(listener);
    return () => {
      listenersRef.current.delete(listener);
    };
  }, []);

  const value = useMemo<BusinessEventContextValue>(
    () => ({ connected, subscribe }),
    [connected, subscribe]
  );

  return (
    <BusinessEventContext.Provider value={value}>{children}</BusinessEventContext.Provider>
  );
}

export function useBusinessEvents(): BusinessEventContextValue {
  const ctx = useContext(BusinessEventContext);
  if (!ctx) {
    throw new Error('useBusinessEvents must be used within BusinessEventProvider');
  }
  return ctx;
}
