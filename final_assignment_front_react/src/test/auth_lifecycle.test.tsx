import { beforeEach, expect, it, vi } from 'vitest';
import { act, renderHook, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { type ReactNode } from 'react';
import { AuthProvider, useAuth } from '../auth/AuthContext';
import { login, refreshAccessToken } from '../api/auth';
import { getCurrentProfile } from '../api/profile';
import { getAccessToken } from '../auth/tokens';
import { refreshSession, resetRefreshState } from '../auth/refreshSession';

vi.mock('../api/auth',()=>({login:vi.fn(),register:vi.fn(),logoutRefresh:vi.fn(),refreshAccessToken:vi.fn()}));
vi.mock('../api/profile',()=>({getCurrentProfile:vi.fn()}));
const token=(owner:string,roles:string[]= ['USER'])=>`header.${btoa(JSON.stringify({sub:owner,roles}))}.signature`;
const deferred=<T,>()=>{let resolve!:(value:T)=>void;const promise=new Promise<T>(yes=>{resolve=yes;});return{promise,resolve};};
function wrapper({children}:{children:ReactNode}){
  return <QueryClientProvider client={new QueryClient()}><MemoryRouter><AuthProvider>{children}</AuthProvider></MemoryRouter></QueryClientProvider>;
}
beforeEach(()=>{vi.clearAllMocks();resetRefreshState();vi.mocked(getCurrentProfile).mockResolvedValue({});});

it('logout immediately clears loading and prevents pending login resurrection',async()=>{
  const response=deferred<{jwtToken:string;refreshToken:string}>();
  vi.mocked(login).mockReturnValue(response.promise);
  const {result}=renderHook(useAuth,{wrapper});
  let pending!:ReturnType<typeof result.current.login>;
  act(()=>{pending=result.current.login('owner-A','synthetic');});
  await act(async()=>{await result.current.logout();});
  expect(result.current.loading).toBe(false);
  response.resolve({jwtToken:token('owner-A'),refreshToken:'refresh-A'});
  await act(async()=>{await pending;});
  expect(result.current.auth).toBeNull();
  expect(getAccessToken()).toBeNull();
});

it('a newer login wins when the older response arrives last',async()=>{
  const old=deferred<{jwtToken:string}>();const current=deferred<{jwtToken:string}>();
  vi.mocked(login).mockReturnValueOnce(old.promise).mockReturnValueOnce(current.promise);
  const {result}=renderHook(useAuth,{wrapper});
  let first!:ReturnType<typeof result.current.login>;let second!:ReturnType<typeof result.current.login>;
  act(()=>{first=result.current.login('owner-A','synthetic');});
  act(()=>{second=result.current.login('owner-B','synthetic');});
  current.resolve({jwtToken:token('owner-B')});await act(async()=>{await second;});
  old.resolve({jwtToken:token('owner-A')});await act(async()=>{await first;});
  expect(result.current.auth?.token).toBe(token('owner-B'));
  expect(getAccessToken()).toBe(token('owner-B'));
});

it('login publishes current same-session credentials after profile loading',async()=>{
  const profile=deferred<{username:string;driverId:number}>();
  vi.mocked(login).mockResolvedValue({jwtToken:token('owner-A'),refreshToken:'refresh-A'});
  vi.mocked(getCurrentProfile).mockReturnValueOnce(profile.promise);
  vi.mocked(refreshAccessToken).mockResolvedValue({accessToken:token('owner-A',['ADMIN']),refreshToken:'rotated-refresh'});
  const {result}=renderHook(useAuth,{wrapper});let pending!:ReturnType<typeof result.current.login>;
  act(()=>{pending=result.current.login('owner-A','synthetic');});
  await waitFor(()=>expect(getCurrentProfile).toHaveBeenCalledTimes(1));
  await act(async()=>{await refreshSession();});
  profile.resolve({username:'owner-A',driverId:7});await act(async()=>{await pending;});
  expect(result.current.auth?.token).toBe(token('owner-A',['ADMIN']));
  expect(result.current.userRole).toBe('ADMIN');
});
