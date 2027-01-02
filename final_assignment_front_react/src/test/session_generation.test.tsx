import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AxiosError, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { refreshAccessToken } from '../api/auth';
import { api, setAuthCallbacks, setRefreshHook } from '../api/client';
import { clearTokens, getAccessToken, getRefreshToken, setTokens, updateSessionTokens } from '../auth/tokens';
import { refreshSession, resetRefreshState } from '../auth/refreshSession';

vi.mock('../api/auth', () => ({ refreshAccessToken: vi.fn() }));
const adapter = api.defaults.adapter;
beforeEach(() => {
  resetRefreshState();
  vi.mocked(refreshAccessToken).mockReset();
  setRefreshHook(null);
  setTokens('old-access', 'old-refresh');
});

it('an update cannot create credentials without a session lifecycle',()=>{
  clearTokens();
  expect(updateSessionTokens(null,'unexpected-access','unexpected-refresh')).toBe(false);
  expect(getAccessToken()).toBeNull();
});
afterEach(() => {
  api.defaults.adapter = adapter;
  setAuthCallbacks();
  setRefreshHook(null);
});

it('R1a: old successful refresh must preserve a newer login', async () => {
  let complete!: (value: { accessToken: string; refreshToken: string }) => void;
  vi.mocked(refreshAccessToken).mockImplementation(() => new Promise(resolve => { complete = resolve; }));
  const pending = refreshSession();
  setTokens('new-login-access', 'new-login-refresh');
  complete({ accessToken: 'old-refresh-result', refreshToken: 'old-refresh-next' });
  await pending;
  expect(getAccessToken()).toBe('new-login-access');
  expect(getRefreshToken()).toBe('new-login-refresh');
});

it('R1b: rejection of old refresh must preserve a newer login', async () => {
  let reject!: (reason: unknown) => void;
  vi.mocked(refreshAccessToken).mockImplementation(() => new Promise((_, no) => { reject = no; }));
  const pending = refreshSession();
  setTokens('new-login-access', 'new-login-refresh');
  reject({ response: { status: 401 } });
  await pending;
  expect(getAccessToken()).toBe('new-login-access');
});

it('R1c: an old HTTP 401 must not clear or navigate the new session', async () => {
  let reject!: (reason: unknown) => void;
  let oldConfig!: InternalAxiosRequestConfig;
  const logout = vi.fn();
  const navigate = vi.fn();
  setAuthCallbacks({ onLogout: logout, onNavigate: navigate });
  api.defaults.adapter = config => {
    oldConfig = config;
    return new Promise<AxiosResponse>((_, no) => { reject = no; });
  };
  const pending = api.get('/audit-old-request').catch(error => error);
  await vi.waitFor(() => expect(oldConfig?.headers.Authorization).toBe('Bearer old-access'));
  setTokens('new-login-access', 'new-login-refresh');
  reject(new AxiosError('old request rejected', 'ERR_BAD_REQUEST', oldConfig, undefined, {
    status: 401, statusText: '', data: {}, headers: {}, config: oldConfig,
  }));
  await pending;
  expect(getAccessToken()).toBe('new-login-access');
  expect(logout).not.toHaveBeenCalled();
  expect(navigate).not.toHaveBeenCalled();
});

it('an old successful HTTP response cannot publish into a newer session', async () => {
  let complete!: (response: AxiosResponse) => void;
  let config!: InternalAxiosRequestConfig;
  api.defaults.adapter = request => { config=request; return new Promise<AxiosResponse>(resolve=>{complete=resolve;}); };
  const pending=api.get('/old-success').catch(error=>error);
  await vi.waitFor(()=>expect(config).toBeDefined());
  setTokens('new-login-access','new-login-refresh');
  complete({data:{owner:'old-account'},status:200,statusText:'',headers:{},config});
  await expect(pending).resolves.toMatchObject({code:'SESSION_CHANGED'});
});

it('old flight completion cannot clear the newer session single-flight', async () => {
  const resolve: Array<(value:{accessToken:string;refreshToken:string})=>void>=[];
  vi.mocked(refreshAccessToken).mockImplementation(()=>new Promise(yes=>resolve.push(yes)));
  const old=refreshSession();
  setTokens('new-login-access','new-login-refresh');
  const current=refreshSession();
  resolve[0]({accessToken:'obsolete',refreshToken:'obsolete-refresh'});
  await old;
  const joined=refreshSession();
  expect(refreshAccessToken).toHaveBeenCalledTimes(2);
  resolve[1]({accessToken:'current-refreshed',refreshToken:'current-refresh'});
  await Promise.all([current,joined]);
  expect(getAccessToken()).toBe('current-refreshed');
});
