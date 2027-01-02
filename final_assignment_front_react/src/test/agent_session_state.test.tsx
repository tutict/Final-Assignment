import { act, renderHook } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { AgentWindowProvider, useAgentWindow } from '../layouts/AgentWindowContext';
import { streamChat, type ChatStreamHandlers } from '../api/aiChat';

const state = vi.hoisted(() => ({ auth: { sessionId: 'account-A', userRole: 'USER', token: 'token-A' } }));
vi.mock('../auth/AuthContext', () => ({ useAuth: () => ({ auth: state.auth }) }));
vi.mock('../api/businessChatAgent', () => ({ resolveBusinessAction: () => null }));
vi.mock('../api/aiChat', async (original) => ({ ...await original<typeof import('../api/aiChat')>(), streamChat: vi.fn() }));
let handlers: ChatStreamHandlers;
const cancel = vi.fn();
beforeEach(() => {
  state.auth = { sessionId: 'account-A', userRole: 'USER', token: 'token-A' };
  cancel.mockClear();
  vi.mocked(streamChat).mockClear().mockImplementation((_request, next) => { handlers = next; return { cancel }; });
});

it('the owning chat provider clears private state and cancels its stream on account replacement', () => {
  const { result, rerender } = renderHook(useAgentWindow, { wrapper: AgentWindowProvider });
  act(() => { result.current.openAgent(); result.current.chat.send('account-A private question'); });
  act(() => { handlers.onEvent?.({ type: 'session', rawType: 'session', sessionKey: 'private-session-A' }); result.current.chat.setInput('private draft A'); });
  state.auth = { sessionId: 'account-B', userRole: 'USER', token: 'token-B' };
  rerender();
  expect(result.current.open).toBe(false);
  expect(result.current.chat.input).toBe('');
  expect(result.current.chat.messages).toEqual([]);
  expect(result.current.chat.streaming).toBe(false);
  expect(cancel).toHaveBeenCalledTimes(1);
  act(() => result.current.chat.send('account-B new question'));
  expect(vi.mocked(streamChat).mock.calls.at(-1)?.[0]).toMatchObject({ conversationWindow: [], sessionKey: undefined });
});

it('same-session token rotation retains chat history, draft and conversation identity', () => {
  const { result, rerender } = renderHook(useAgentWindow, { wrapper: AgentWindowProvider });
  act(() => { result.current.openAgent(); result.current.chat.send('current private question'); });
  act(() => { handlers.onChunk({ text: 'current answer', isFallback: false, sessionKey: 'current-chat' }); handlers.onDone?.(); result.current.chat.setInput('current draft'); });
  state.auth = { ...state.auth, token: 'rotated' };
  rerender();
  expect(result.current.open).toBe(true);
  expect(result.current.chat.input).toBe('current draft');
  expect(result.current.chat.messages.some(message => message.formalContent === 'current private question')).toBe(true);
  expect(cancel).not.toHaveBeenCalled();
  act(() => result.current.chat.send('next question'));
  expect(vi.mocked(streamChat).mock.calls.at(-1)?.[0]).toMatchObject({ sessionKey: 'current-chat', conversationWindow: [{ role: 'user', content: 'current private question' }, { role: 'assistant', content: 'current answer' }] });
});
