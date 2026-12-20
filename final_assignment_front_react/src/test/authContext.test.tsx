import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from '../auth/AuthContext';
import { login } from '../api/auth';

const refresh = vi.hoisted(() => ({ listener: undefined as ((token: string) => void) | undefined }));
vi.mock('../api/auth', () => ({ login: vi.fn(), register: vi.fn(), logoutRefresh: vi.fn() }));
vi.mock('../api/profile', () => ({ getCurrentProfile: vi.fn().mockResolvedValue({}) }));
vi.mock('../api/client', () => ({ clearStoredAuth: vi.fn(), setAuthCallbacks: vi.fn(), setAuthToken: vi.fn(), setRefreshHook: vi.fn() }));
vi.mock('../auth/refreshSession', () => ({
  refreshSession: vi.fn(),
  onAccessTokenRefreshed: (listener: (token: string) => void) => { refresh.listener = listener; return () => { refresh.listener = undefined; }; },
}));

const tokenFor = (roles: string | string[]) => `header.${btoa(JSON.stringify({ roles }))}.signature`;

function Probe() {
  const auth = useAuth();
  return <><output data-testid="role">{auth.userRole}</output><output data-testid="roles">{auth.roles.join(',')}</output>
    <button onClick={() => void auth.login('admin', 'example')}>登录测试</button></>;
}

function renderAuth() {
  render(<QueryClientProvider client={new QueryClient()}><MemoryRouter><AuthProvider><Probe /></AuthProvider></MemoryRouter></QueryClientProvider>);
}

describe('authentication roles', () => {
  it.each(['ADMIN,SUPER_ADMIN', 'SUPER_ADMIN,ADMIN', ['ROLE_ADMIN', 'ROLE_SUPER_ADMIN']])('derives the display role from JWT roles on reload: %j', (roles) => {
    localStorage.setItem('authToken', tokenFor(roles));
    localStorage.setItem('userRole', 'ADMIN');
    renderAuth();
    expect(screen.getByTestId('role')).toHaveTextContent('SUPER_ADMIN');
    expect(screen.getByTestId('roles')).toHaveTextContent('ADMIN');
  });

  it('chooses the same role at login and removes old privileges when the token is refreshed', async () => {
    vi.mocked(login).mockResolvedValue({ jwtToken: tokenFor('ADMIN,SUPER_ADMIN') });
    renderAuth();
    fireEvent.click(screen.getByText('登录测试'));
    await waitFor(() => expect(screen.getByTestId('role')).toHaveTextContent('SUPER_ADMIN'));
    expect(localStorage.getItem('userRole')).toBe('SUPER_ADMIN');
    refresh.listener?.(tokenFor(['ROLE_APPEAL_REVIEWER']));
    await waitFor(() => expect(screen.getByTestId('role')).toHaveTextContent('APPEAL_REVIEWER'));
    expect(screen.getByTestId('roles')).not.toHaveTextContent('SUPER_ADMIN');
    refresh.listener?.(tokenFor([]));
    await waitFor(() => expect(screen.getByTestId('roles')).toBeEmptyDOMElement());
    expect(screen.getByTestId('role')).toHaveTextContent('USER');
  });
});
