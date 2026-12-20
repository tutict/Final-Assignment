import { afterEach, describe, expect, it, vi } from 'vitest';
import { streamChat } from '../api/aiChat';

const frame = (type: string, extra = {}) => `data: ${JSON.stringify({ type, ...extra })}\n\n`;
const handlers = () => ({ onChunk: vi.fn(), onEvent: vi.fn(), onDone: vi.fn(), onError: vi.fn() });
const flush = async () => { for (let i = 0; i < 12; i++) await Promise.resolve(); };

function respond(chunks: string[], close = false) {
  vi.stubGlobal('fetch', vi.fn((_url: string, init: RequestInit) => {
    const body = new ReadableStream<Uint8Array>({
      start(controller) {
        init.signal?.addEventListener('abort', () => {
          if (!close) controller.error(new DOMException('signal is aborted without reason', 'AbortError'));
        });
        chunks.forEach((chunk) => controller.enqueue(new TextEncoder().encode(chunk)));
        if (close) controller.close();
      },
    });
    return Promise.resolve(new Response(body));
  }));
}

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

describe('AI stream lifecycle', () => {
  it('reports done once and ignores abort errors and events after completion', async () => {
    respond([frame('token', { token: '你好' }), frame('done') + frame('error', { payload: { message: 'late error' } })]);
    const callbacks = handlers();
    streamChat({ message: '查询申诉' }, callbacks);
    await flush();
    expect(callbacks.onChunk).toHaveBeenCalledWith(expect.objectContaining({ text: '你好' }));
    expect(callbacks.onDone).toHaveBeenCalledTimes(1);
    expect(callbacks.onError).not.toHaveBeenCalled();
  });

  it('reports a server error once without a subsequent done or abort error', async () => {
    respond([frame('error', { payload: { message: '工具执行失败' } })]);
    const callbacks = handlers();
    streamChat({ message: 'test' }, callbacks);
    await flush();
    expect(callbacks.onError).toHaveBeenCalledExactlyOnceWith('工具执行失败');
    expect(callbacks.onDone).not.toHaveBeenCalled();
  });

  it('preserves SSE frames split across network chunks and line boundaries', async () => {
    respond(['event: token\n', 'data: {"token":"分', '片"}\n', '\n', frame('done')]);
    const callbacks = handlers();
    streamChat({ message: 'test' }, callbacks);
    await flush();
    expect(callbacks.onChunk).toHaveBeenCalledWith(expect.objectContaining({ text: '分片' }));
    expect(callbacks.onDone).toHaveBeenCalledTimes(1);
    expect(callbacks.onError).not.toHaveBeenCalled();
  });

  it('allows the user to stop without reporting a network error or completion', async () => {
    respond([]);
    const callbacks = handlers();
    const session = streamChat({ message: 'test' }, callbacks);
    await flush();
    session.cancel();
    await flush();
    expect(callbacks.onError).not.toHaveBeenCalled();
    expect(callbacks.onDone).not.toHaveBeenCalled();
  });

  it('completes once on a clean EOF', async () => {
    respond([frame('token', { token: '完成' })], true);
    const callbacks = handlers();
    streamChat({ message: 'test' }, callbacks);
    await flush();
    expect(callbacks.onDone).toHaveBeenCalledTimes(1);
    expect(callbacks.onError).not.toHaveBeenCalled();
  });

  it('keeps genuine network errors visible', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('network disconnected')));
    const callbacks = handlers();
    streamChat({ message: 'test' }, callbacks);
    await flush();
    expect(callbacks.onError).toHaveBeenCalledExactlyOnceWith('network disconnected');
    expect(callbacks.onDone).not.toHaveBeenCalled();
  });

  it.each([false, true])('times out once, including after the first token: %s', async (hasToken) => {
    vi.useFakeTimers();
    respond(hasToken ? [frame('token', { token: '开始' })] : []);
    const callbacks = handlers();
    streamChat({ message: 'test' }, callbacks);
    await flush();
    await vi.advanceTimersByTimeAsync(hasToken ? 90_000 : 45_000);
    await flush();
    expect(callbacks.onError).toHaveBeenCalledExactlyOnceWith('AI 服务响应超时，请稍后重试');
    expect(callbacks.onDone).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });
});
