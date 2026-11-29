import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, renderHook } from '@testing-library/react';
import { useConfirm } from '../hooks/useConfirm';

afterEach(() => vi.restoreAllMocks());

describe('confirmation action ownership', () => {
  it('dispatches one action when confirmation is invoked again before completion', async () => {
    const actions: unknown[] = [];
    const successes: unknown[] = [];
    let resolveAction!: (value: string) => void;
    const pending = new Promise<string>((resolve) => { resolveAction = resolve; });
    const { result } = renderHook(() => useConfirm(async (value) => {
      actions.push(value);
      return pending;
    }, { onSuccess: (value) => successes.push(value) }));
    let first!: ReturnType<typeof result.current.confirm>;
    let second!: ReturnType<typeof result.current.confirm>;

    act(() => {
      first = result.current.confirm('first');
      second = result.current.confirm('second');
    });
    expect(actions).toEqual(['first']);
    expect(result.current.loading).toBe(true);

    await act(async () => {
      resolveAction('saved');
      await Promise.all([first, second]);
    });
    expect(successes).toEqual(['saved']);
    expect(result.current.loading).toBe(false);
  });

  it('allows a new confirmation after failure and reports each outcome once', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {});
    const outcomes: string[] = [];
    let attempts = 0;
    const { result } = renderHook(() => useConfirm(async () => {
      attempts += 1;
      if (attempts === 1) throw new Error('offline');
      return 'saved';
    }, {
      onError: () => outcomes.push('failed'),
      onSuccess: () => outcomes.push('saved'),
    }));

    await act(async () => { await result.current.confirm(); });
    expect(result.current.loading).toBe(false);
    await act(async () => { await result.current.confirm(); });
    expect(outcomes).toEqual(['failed', 'saved']);
    expect(attempts).toBe(2);
  });

  it('does not log request credentials while preserving the original error for its owner', async () => {
    const logged: unknown[][] = [];
    vi.spyOn(console, 'error').mockImplementation((...args) => { logged.push(args); });
    const error = Object.assign(new Error('Request failed'), {
      config: { headers: { Authorization: 'Bearer synthetic-secret' }, data: { password: 'synthetic-password' } },
    });
    let reported: unknown;
    const { result } = renderHook(() => useConfirm(async () => { throw error; }, { onError: (value) => { reported = value; } }));
    await act(async () => { await result.current.confirm(); });
    expect(reported).toBe(error);
    expect(JSON.stringify(logged)).not.toContain('synthetic-secret');
    expect(JSON.stringify(logged)).not.toContain('synthetic-password');
  });
});
