import type { ProgressItem } from '../api/progress';
import { captureSession, onSessionChanged } from '../auth/tokens';

const PREFIX = 'progress-detail:';
const storageKey = (sessionId: string, id: number) => `${PREFIX}${sessionId}:${id}`;

export interface ProgressRouteState {
  progressItem: ProgressItem;
  progressSessionId: string | null;
}

export function progressRouteState(item: ProgressItem): ProgressRouteState {
  return { progressItem: item, progressSessionId: captureSession().id };
}

export function isCurrentProgressItem(item: ProgressItem | undefined, sessionId: string | null | undefined, id: string | undefined): item is ProgressItem {
  const session = captureSession();
  return Boolean(session.accessToken && session.id && sessionId === session.id &&
    id && Number.isFinite(Number(id)) && item?.id === Number(id) && !isRememberedProgressDeleted(id));
}

export function isRememberedProgressDeleted(id: string | undefined): boolean {
  const session = captureSession();
  if (!id || !session.id || typeof sessionStorage === 'undefined') return false;
  try {
    return sessionStorage.getItem(storageKey(session.id, Number(id))) === 'null';
  } catch { return false; }
}

export function forgetProgressItem(id: number) {
  const session = captureSession();
  if (!session.accessToken || !session.id || typeof sessionStorage === 'undefined') return;
  try {
    // Retain only a deletion marker so older history entries cannot restore the item.
    sessionStorage.setItem(storageKey(session.id, id), 'null');
  } catch { /* Storage is optional; the command remains successful. */ }
}

onSessionChanged(() => {
  // This optional projection must not prevent a session transition.
  try {
    for (let index = sessionStorage.length - 1; index >= 0; index--) {
      const key = sessionStorage.key(index);
      if (key?.startsWith(PREFIX)) sessionStorage.removeItem(key);
    }
  } catch { /* A blocked cache remains unreadable; current tagged route state is usable. */ }
});

export function rememberProgressItem(item: ProgressItem) {
  if (item.id == null || typeof sessionStorage === 'undefined') return;
  const session = captureSession();
  if (!session.accessToken || !session.id) return;
  try {
    sessionStorage.setItem(storageKey(session.id, item.id), JSON.stringify(progressRouteState(item)));
  } catch { /* Cache is optional; navigation carries a current-session snapshot. */ }
}

export function readRememberedProgressItem(id: string | undefined): ProgressItem | undefined {
  if (!id || typeof sessionStorage === 'undefined') return undefined;
  const numeric = Number(id);
  if (!Number.isFinite(numeric)) return undefined;
  const session = captureSession();
  if (!session.accessToken || !session.id) return undefined;
  try {
    const raw = sessionStorage.getItem(storageKey(session.id, numeric));
    if (!raw) return undefined;
    const parsed = JSON.parse(raw) as ProgressRouteState;
    if (!isCurrentProgressItem(parsed?.progressItem, parsed?.progressSessionId, id)) return undefined;
    return parsed.progressItem;
  } catch {
    return undefined;
  }
}
