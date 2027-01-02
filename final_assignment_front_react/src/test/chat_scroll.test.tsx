import { act, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import AiChatPanel from '../components/AiChatPanel';

const state = vi.hoisted(() => ({ messages: [{ role: 'user', formalContent: 'Earlier question', thinkContent: '', isSystem: false }], input: 'New question' }));
const send = vi.fn();
vi.mock('../auth/AuthContext', () => ({ useAuth: () => ({ auth: { userRole: 'USER' } }) }));
vi.mock('../layouts/AgentWindowContext', () => ({ useOptionalAgentWindow: () => ({ chat: { ...state, setInput: vi.fn(), webSearch: false, setWebSearch: vi.fn(), streaming: false, error: null, searchResults: [], send, stop: vi.fn() } }) }));
const scrollTo = vi.fn();
const scrollIntoView = vi.fn();
beforeEach(() => {
  state.messages = [{ role: 'user', formalContent: 'Earlier question', thinkContent: '', isSystem: false }];
  send.mockClear(); scrollTo.mockClear(); scrollIntoView.mockClear();
  vi.spyOn(HTMLElement.prototype, 'scrollIntoView').mockImplementation(scrollIntoView);
  Object.defineProperty(HTMLElement.prototype, 'scrollTo', { configurable: true, value: scrollTo });
});
function page() { return <MemoryRouter><AiChatPanel compact /></MemoryRouter>; }
function messageRegion() { return document.querySelector('.chat-messages') as HTMLElement; }
function metrics(node: HTMLElement, top: number) {
  Object.defineProperties(node, { scrollHeight: { configurable: true, value: 1000 }, clientHeight: { configurable: true, value: 300 }, scrollTop: { configurable: true, writable: true, value: top } });
}
function appendReply() { state.messages = [...state.messages, { role: 'assistant', formalContent: 'New answer', thinkContent: '', isSystem: false }]; }

it('follows new messages inside its own scroll region', () => {
  const view = render(page()); const node = messageRegion(); metrics(node, 700); scrollTo.mockClear();
  appendReply(); view.rerender(page());
  expect(scrollTo).toHaveBeenCalledWith({ top: 1000, behavior: 'instant' });
  expect(scrollIntoView).not.toHaveBeenCalled();
});

it('incoming messages preserve the position while reading older history', () => {
  const view = render(page()); const node = messageRegion(); metrics(node, 100); fireEvent.scroll(node); scrollTo.mockClear(); scrollIntoView.mockClear();
  appendReply(); view.rerender(page());
  expect(node.scrollTop).toBe(100);
  expect(scrollTo).not.toHaveBeenCalled();
  expect(scrollIntoView).not.toHaveBeenCalled();
  expect(screen.getByRole('button', { name: '返回最新消息' })).toBeInTheDocument();
});

it('returning to latest or sending explicitly resumes following', () => {
  render(page()); const node = messageRegion(); metrics(node, 100); fireEvent.scroll(node); scrollTo.mockClear();
  fireEvent.click(screen.getByRole('button', { name: '返回最新消息' }));
  expect(scrollTo).toHaveBeenCalledWith({ top: 1000, behavior: 'instant' });
  fireEvent.scroll(node); scrollTo.mockClear();
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  expect(send).toHaveBeenCalledOnce();
  expect(scrollTo).toHaveBeenCalledWith({ top: 1000, behavior: 'instant' });
});

it('the message region supports keyboard scrolling', () => {
  render(page());
  expect(screen.getByRole('region', { name: '聊天消息' })).toHaveAttribute('tabindex', '0');
});

it('an explicit jump wins over a queued scroll event before React commits', () => {
  render(page()); const node = messageRegion(); metrics(node, 100); fireEvent.scroll(node); scrollTo.mockClear();
  scrollTo.mockImplementation(function(this: HTMLElement, options: ScrollToOptions) {
    this.scrollTop = Math.min(options.top ?? 0, this.scrollHeight - this.clientHeight);
  });
  act(() => {
    fireEvent.click(screen.getByRole('button', { name: '返回最新消息' }));
    fireEvent.scroll(node);
  });
  expect(node.scrollTop).toBe(700);
  expect(screen.queryByRole('button', { name: '返回最新消息' })).not.toBeInTheDocument();
});

it('Home and End scroll the focused message region without a competing native animation', () => {
  render(page()); const node = messageRegion(); metrics(node, 700); scrollTo.mockClear();
  fireEvent.keyDown(node, { key: 'Home' });
  expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'instant' });
  fireEvent.keyDown(node, { key: 'End' });
  expect(scrollTo).toHaveBeenCalledWith({ top: 1000, behavior: 'instant' });
});
