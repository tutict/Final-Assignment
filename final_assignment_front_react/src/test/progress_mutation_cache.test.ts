import { beforeEach, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { deleteProgress, updateProgressStatus } from '../api/progress';
import { setTokens } from '../auth/tokens';
import { isCurrentProgressItem, progressRouteState, readRememberedProgressItem, rememberProgressItem } from '../utils/progressDetailCache';

vi.mock('../api/client', () => ({ api: { get: vi.fn(), put: vi.fn(), delete: vi.fn() }, generateIdempotencyKey: () => 'test-key' }));
const item = { id: 77, username: 'owner', title: 'Original progress', status: 'Pending', submitTime: '2027-01-02T00:00:00' };
beforeEach(() => { sessionStorage.clear(); setTokens('access', 'refresh'); rememberProgressItem(item); });

it('a successful status update refreshes the shared projection for every caller', async () => {
  vi.mocked(api.get).mockResolvedValue({ data: item });
  vi.mocked(api.put).mockResolvedValue({ data: { ...item, businessStatus: 'Completed' } });
  const updated = await updateProgressStatus(77, 'Completed');
  expect(readRememberedProgressItem('77')).toEqual(updated);
});

it('successful deletion removes cached detail and rejects older same-session route snapshots', async () => {
  const route = progressRouteState(item);
  vi.mocked(api.delete).mockResolvedValue({ data: undefined });
  await deleteProgress(77);
  expect(readRememberedProgressItem('77')).toBeUndefined();
  expect(isCurrentProgressItem(route.progressItem, route.progressSessionId, '77')).toBe(false);
});

it('a failed deletion retains its existing projection', async () => {
  vi.mocked(api.delete).mockRejectedValue(new Error('failure'));
  await expect(deleteProgress(77)).rejects.toThrow('failure');
  expect(readRememberedProgressItem('77')).toEqual(item);
});
