import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { act, cleanup, render, screen } from '@testing-library/react';
import { BusinessEventProvider, useBusinessEvents } from '../realtime/BusinessEventContext';
import { captureSession, clearTokens, setTokens, updateSessionTokens } from '../auth/tokens';

const state = vi.hoisted(() => ({ auth: { token: 'old-synthetic-token' } as { token: string } | null }));
vi.mock('../auth/AuthContext', () => ({ useAuth: () => ({ auth: state.auth }) }));
class Socket {
  static CONNECTING = 0; static OPEN = 1; static CLOSING = 2;
  static instances: Socket[] = [];
  readyState = 0;
  onopen: ((event: unknown) => void) | null = null;
  onclose: ((event: unknown) => void) | null = null;
  onerror: ((event: unknown) => void) | null = null;
  onmessage: ((event: unknown) => void) | null = null;
  constructor(readonly url: string) { Socket.instances.push(this); }
  close() { this.readyState = 3; }
}
function Probe() { return <output data-testid="connected">{String(useBusinessEvents().connected)}</output>; }
beforeEach(()=>{Socket.instances=[];state.auth={token:'old-synthetic-token'};setTokens('old-synthetic-token','old-refresh');});
afterEach(() => {cleanup();vi.clearAllTimers();vi.useRealTimers();vi.unstubAllGlobals();});

it('R3: a pending old ticket must not reconnect after logout', async () => {
  let complete!: (value: unknown) => void;
  const ticket = new Promise(resolve => { complete = resolve; });
  vi.stubGlobal('fetch', vi.fn(() => ticket));
  vi.stubGlobal('WebSocket', Socket);
  setTokens('old-synthetic-token', 'old-refresh');
  const view = render(<BusinessEventProvider><Probe /></BusinessEventProvider>);
  clearTokens();
  state.auth = null;
  view.rerender(<BusinessEventProvider><Probe /></BusinessEventProvider>);
  await act(async () => {
    complete({ ok: true, status: 200, json: async () => ({ ticket: 'obsolete-synthetic-ticket' }) });
    await Promise.resolve();
  });
  if (Socket.instances[0]) await act(async () => Socket.instances[0].onopen?.({}));
  console.info('R3_FACTS', JSON.stringify({ sockets: Socket.instances.length, auth: state.auth, connected: screen.getByTestId('connected').textContent }));
  expect(Socket.instances).toHaveLength(0);
  expect(screen.getByTestId('connected')).toHaveTextContent('false');
});

it('same-session refresh cannot reset an exhausted retry cycle',async()=>{
  vi.useFakeTimers();
  const fetch=vi.fn().mockResolvedValue({ok:false,status:503});
  vi.stubGlobal('fetch',fetch);vi.stubGlobal('WebSocket',Socket);
  const view=render(<BusinessEventProvider><Probe/></BusinessEventProvider>);
  await act(async()=>{await Promise.resolve();});
  for(const delay of [1000,2000])await act(async()=>{await vi.advanceTimersByTimeAsync(delay);});
  updateSessionTokens(captureSession().id,'rotated-token','rotated-refresh');
  state.auth={token:'rotated-token'};view.rerender(<BusinessEventProvider><Probe/></BusinessEventProvider>);
  for(const delay of [4000,8000,15000])await act(async()=>{await vi.advanceTimersByTimeAsync(delay);});
  expect(fetch).toHaveBeenCalledTimes(6);
  await act(async()=>{await vi.advanceTimersByTimeAsync(60000);});
  expect(fetch).toHaveBeenCalledTimes(6);
});

it('old ticket rejection cannot schedule retries after logout',async()=>{
  vi.useFakeTimers();let reject!:(error:Error)=>void;
  const fetch=vi.fn(()=>new Promise((_,no)=>{reject=no;}));
  vi.stubGlobal('fetch',fetch);vi.stubGlobal('WebSocket',Socket);
  const view=render(<BusinessEventProvider><Probe/></BusinessEventProvider>);
  clearTokens();state.auth=null;view.rerender(<BusinessEventProvider><Probe/></BusinessEventProvider>);
  await act(async()=>{reject(new Error('old ticket failed'));await Promise.resolve();});
  await act(async()=>{await vi.advanceTimersByTimeAsync(60000);});
  expect(fetch).toHaveBeenCalledTimes(1);
  expect(screen.getByTestId('connected')).toHaveTextContent('false');
});

it('an old socket close callback cannot clear a newer connection',async()=>{
  vi.useFakeTimers();
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue({ok:true,json:async()=>({ticket:'synthetic-ticket'})}));
  vi.stubGlobal('WebSocket',Socket);
  render(<BusinessEventProvider><Probe/></BusinessEventProvider>);
  await act(async()=>{await Promise.resolve();});
  const old=Socket.instances[0];old.readyState=1;
  await act(async()=>{old.onopen?.({});});
  const oldClose=old.onclose!;old.readyState=3;
  await act(async()=>{oldClose({});await vi.advanceTimersByTimeAsync(1000);});
  const current=Socket.instances[1];current.readyState=1;
  await act(async()=>{current.onopen?.({});});
  await act(async()=>{oldClose({});});
  expect(screen.getByTestId('connected')).toHaveTextContent('true');
  expect(Socket.instances).toHaveLength(2);
});
