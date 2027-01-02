import { afterEach, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import ProgressDetailPage from '../pages/shared/ProgressDetailPage';
import { getProgress } from '../api/progress';
import { clearStoredAuth } from '../api/client';
import { captureSession, setTokens, updateSessionTokens } from '../auth/tokens';
import { progressRouteState, readRememberedProgressItem, rememberProgressItem } from '../utils/progressDetailCache';

vi.mock('../auth/AuthContext', () => ({
  useAuth: () => ({ auth: { token: 'account-B-synthetic-token', roles: ['USER'], userName: 'owner-B' }, userRole: 'USER' }),
}));
vi.mock('../hooks/useProgress', () => ({
  useProgress: () => ({ items: [], isLoading: false }),
  progressStatusLabel: (status: string) => status,
}));
vi.mock('../api/progress', () => ({ getProgress: vi.fn(), deleteProgress: vi.fn() }));
afterEach(() => sessionStorage.clear());

it('R6: a new account must not display the previous account progress cache', async () => {
  sessionStorage.clear();
  setTokens('account-A-synthetic-token', 'account-A-refresh');
  rememberProgressItem({ id: 77, username: 'owner-A', title: 'Owner A private progress', details: 'Owner A private details', status: 'Processing', submitTime: '2027-01-02T00:00:00' });
  clearStoredAuth();
  setTokens('account-B-synthetic-token', 'account-B-refresh');
  vi.mocked(getProgress).mockRejectedValue({ response: { status: 403 } });
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={client}>
    <MemoryRouter initialEntries={['/progressDetailPage/77']}>
      <Routes><Route path="/progressDetailPage/:id" element={<ProgressDetailPage />} /></Routes>
    </MemoryRouter>
  </QueryClientProvider>);
  console.info('R6_FACTS', JSON.stringify({ oldOwnerVisible: Boolean(screen.queryByText('Owner A private progress')), oldDetailsVisible: Boolean(screen.queryByText('Owner A private details')), serverReads: vi.mocked(getProgress).mock.calls.length }));
  expect(screen.queryByText('Owner A private progress')).not.toBeInTheDocument();
  expect(screen.queryByText('Owner A private details')).not.toBeInTheDocument();
});

const currentItem={id:77,username:'owner-B',title:'Current owner progress',status:'Processing',submitTime:'2027-01-02T00:00:00'};

it('same-session credential refresh retains the remembered snapshot',()=>{
  setTokens('current-access','current-refresh');
  rememberProgressItem(currentItem);
  updateSessionTokens(captureSession().id,'refreshed-access','refreshed-token');
  expect(readRememberedProgressItem('77')).toEqual(currentItem);
});

it.each(['old-session','wrong-id'])('rejects %s route state',kind=>{
  setTokens('owner-A','refresh-A');
  const state=progressRouteState({...currentItem,id:kind==='wrong-id'?78:77});
  if(kind==='old-session')setTokens('owner-B','refresh-B');
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={[{pathname:'/progressDetailPage/77',state}]}>
    <Routes><Route path="/progressDetailPage/:id" element={<ProgressDetailPage/>}/></Routes>
  </MemoryRouter></QueryClientProvider>);
  expect(screen.queryByText('Current owner progress')).not.toBeInTheDocument();
});

it('accepts current-session route state for the requested record',()=>{
  setTokens('owner-B','refresh-B');
  const state=progressRouteState(currentItem);
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={[{pathname:'/progressDetailPage/77',state}]}>
    <Routes><Route path="/progressDetailPage/:id" element={<ProgressDetailPage/>}/></Routes>
  </MemoryRouter></QueryClientProvider>);
  expect(screen.getByText('Current owner progress')).toBeInTheDocument();
});

it('older history state cannot replace a newer remembered projection', () => {
  setTokens('owner-B', 'refresh-B');
  const state = progressRouteState(currentItem);
  const updated = { ...currentItem, title: 'Updated current progress', status: 'Completed' };
  rememberProgressItem(updated);
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={[{ pathname: '/progressDetailPage/77', state }]}>
    <Routes><Route path="/progressDetailPage/:id" element={<ProgressDetailPage />} /></Routes>
  </MemoryRouter></QueryClientProvider>);
  expect(screen.getByText('Updated current progress')).toBeInTheDocument();
  expect(readRememberedProgressItem('77')).toEqual(updated);
});
