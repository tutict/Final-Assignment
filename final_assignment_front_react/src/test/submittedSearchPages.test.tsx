import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { api } from '../api/client';
import LoginLogPage from '../pages/manager/LoginLogPage';
import OperationLogPage from '../pages/manager/OperationLogPage';
import UserManagementPage from '../pages/manager/UserManagementPage';
import { renderQueryPage } from './queryTestUtils';

const originalAdapter = api.defaults.adapter;
const requests: Array<{ url: string; params: Record<string, unknown> }> = [];
const users = [
  { userId: 1, username: 'alpha', realName: '甲管理员', status: 'Active', email: 'alpha@example.test', contactNumber: '10000000001', department: '验证部门', position: '测试', gender: 'Other' },
  { userId: 2, username: 'beta', realName: '乙管理员', status: 'Active', email: 'beta@example.test', contactNumber: '10000000002', department: '验证部门', position: '测试', gender: 'Other' },
];
const loginLogs = users.map((user) => ({
  logId: user.userId, username: user.username, loginTime: '2026-11-29T09:00:00', logoutTime: '2026-11-29T10:00:00', loginResult: user.userId === 1 ? 'Success' : 'Failed', failureReason: '', loginIp: '127.0.0.1', loginLocation: '上海', browserType: 'Chrome', osType: 'Windows', deviceType: 'Desktop',
}));
const operationLogs = users.map((user) => ({
  logId: user.userId, userId: user.userId === 1 ? 42 : 43, username: user.username, operationType: 'UPDATE', operationModule: '车辆信息', operationFunction: '更新记录', operationContent: '合成验证记录', operationTime: '2026-11-29T09:00:00', requestMethod: 'PUT', requestUrl: '/api/vehicles', requestIp: '127.0.0.1', operationResult: user.userId === 1 ? 'Success' : 'Failed', errorMessage: '', executionTime: 5,
}));

beforeEach(() => {
  requests.length = 0;
  // Preserve the actual API functions, interceptors, query keys and rendering.
  // Only the HTTP transport is replaced with complete synthetic records.
  api.defaults.adapter = async (config) => {
    const url = config.url || '';
    const params = config.params || {};
    requests.push({ url, params });
    let data: unknown[] = url.startsWith('/api/users') ? users
      : url.startsWith('/api/logs/operation') ? operationLogs : loginLogs;
    if (url.includes('/search/username')) data = data.filter((row) => String((row as { username: string }).username).startsWith(String(params.username)));
    if (url.includes('/search/user/')) data = operationLogs.filter((row) => String(row.userId) === url.split('/').at(-1));
    if (url === '/api/logs/login/search/result') data = loginLogs.filter((row) => row.loginResult === params.result);
    if (url === '/api/logs/operation/search/result') data = operationLogs.filter((row) => row.operationResult === params.operationResult);
    if (url === '/api/users/search/real-name/prefix') data = users.filter((row) => row.realName.startsWith(String(params.realName)));
    return { data, status: 200, statusText: 'OK', headers: {}, config };
  };
});
afterEach(() => { api.defaults.adapter = originalAdapter; });

const cases = [
  { name: 'login logs', page: <LoginLogPage />, listUrl: '/api/logs/login', value: 'alpha', searchUrl: '/api/logs/login/search/username', nextType: 'result', nextValue: 'Failed', nextSearchUrl: '/api/logs/login/search/result' },
  { name: 'operation logs', page: <OperationLogPage />, listUrl: '/api/logs/operation', value: '42', searchUrl: '/api/logs/operation/search/user/42', nextType: 'operationResult', nextValue: 'Failed', nextSearchUrl: '/api/logs/operation/search/result' },
  { name: 'managed users', page: <UserManagementPage />, listUrl: '/api/users', value: 'alpha', searchUrl: '/api/users/search/username/prefix', nextType: 'real-name', nextValue: '乙', nextSearchUrl: '/api/users/search/real-name/prefix' },
];

describe.each(cases)('$name submitted search', ({ page, listUrl, value, searchUrl, nextType, nextValue, nextSearchUrl }) => {
  it('does not issue list requests while typing an unsubmitted draft', async () => {
    const user = userEvent.setup();
    renderQueryPage(page);
    await screen.findByRole('cell', { name: 'alpha' });
    await user.type(screen.getByRole('textbox'), value);
    expect(requests.filter((request) => request.url === listUrl)).toHaveLength(1);
    expect(requests.filter((request) => request.url.includes('/search/'))).toHaveLength(0);
  });

  it('retains submitted results when the input draft is edited', async () => {
    const user = userEvent.setup();
    renderQueryPage(page);
    await screen.findByRole('cell', { name: 'alpha' });
    await user.type(screen.getByRole('textbox'), value);
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument());
    const requestCount = requests.length;
    await user.clear(screen.getByRole('textbox'));
    await user.type(screen.getByRole('textbox'), value === '42' ? '43' : 'beta');
    expect(requests).toHaveLength(requestCount);
    expect(screen.getByRole('cell', { name: 'alpha' })).toBeInTheDocument();
  });

  it('refreshes when the same submitted search is explicitly requested again', async () => {
    const user = userEvent.setup();
    renderQueryPage(page);
    await screen.findByRole('cell', { name: 'alpha' });
    await user.type(screen.getByRole('textbox'), value);
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(requests.filter((request) => request.url === searchUrl)).toHaveLength(1));
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(requests.filter((request) => request.url === searchUrl)).toHaveLength(2));
  });

  it('keeps submitted results and sends no requests when the draft field changes', async () => {
    const user = userEvent.setup();
    renderQueryPage(page);
    await screen.findByRole('cell', { name: 'alpha' });
    await user.type(screen.getByRole('textbox'), value);
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument());
    const requestCount = requests.length;

    await user.selectOptions(screen.getByRole('combobox', { name: '检索字段' }), nextType);
    expect(screen.getByRole('textbox')).toHaveValue('');
    expect(requests).toHaveLength(requestCount);
    expect(screen.getByRole('cell', { name: 'alpha' })).toBeInTheDocument();
    expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '清空' })).toBeEnabled();

    await user.type(screen.getByRole('textbox'), nextValue);
    expect(requests).toHaveLength(requestCount);
    expect(screen.getByRole('cell', { name: 'alpha' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(requests.filter((request) => request.url === nextSearchUrl)).toHaveLength(1));
    expect(await screen.findByRole('cell', { name: 'beta' })).toBeInTheDocument();
    expect(screen.queryByRole('cell', { name: 'alpha' })).not.toBeInTheDocument();
  });

  it('can clear submitted results after the input draft is manually emptied', async () => {
    const user = userEvent.setup();
    renderQueryPage(page);
    await screen.findByRole('cell', { name: 'alpha' });
    await user.type(screen.getByRole('textbox'), value);
    await user.click(screen.getByRole('button', { name: '检索' }));
    await waitFor(() => expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument());
    await user.clear(screen.getByRole('textbox'));
    expect(screen.getByRole('button', { name: '清空' })).toBeEnabled();
    await user.click(screen.getByRole('button', { name: '清空' }));
    expect(await screen.findByRole('cell', { name: 'beta' })).toBeInTheDocument();
  });
});

it('applies managed-user email filtering only after submission', async () => {
  const user = userEvent.setup();
  renderQueryPage(<UserManagementPage />);
  await screen.findByRole('cell', { name: 'alpha' });
  await user.selectOptions(screen.getByRole('combobox'), 'email');
  await user.type(screen.getByRole('textbox'), 'alpha@');
  await user.click(screen.getByRole('button', { name: '检索' }));
  await waitFor(() => expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument());
  await user.clear(screen.getByRole('textbox'));
  await user.type(screen.getByRole('textbox'), 'beta@');
  expect(screen.getByRole('cell', { name: 'alpha' })).toBeInTheDocument();
  expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument();
});

it('clearing restores both the draft and the submitted unfiltered list', async () => {
  const user = userEvent.setup();
  renderQueryPage(<LoginLogPage />);
  await screen.findByRole('cell', { name: 'alpha' });
  await user.type(screen.getByRole('textbox'), 'alpha');
  await user.click(screen.getByRole('button', { name: '检索' }));
  await waitFor(() => expect(screen.queryByRole('cell', { name: 'beta' })).not.toBeInTheDocument());
  await user.click(screen.getByRole('button', { name: '清空' }));
  expect(screen.getByRole('textbox')).toHaveValue('');
  expect(await screen.findByRole('cell', { name: 'beta' })).toBeInTheDocument();
});

it('preserves a 64-bit user ID exactly instead of rounding through Number', async () => {
  const user = userEvent.setup();
  renderQueryPage(<OperationLogPage />);
  await screen.findByRole('cell', { name: 'alpha' });
  await user.type(screen.getByRole('textbox'), '9223372036854775806');
  await user.click(screen.getByRole('button', { name: '检索' }));
  await waitFor(() => expect(requests.some((request) => request.url === '/api/logs/operation/search/user/9223372036854775806')).toBe(true));
});

it('explains a nonnumeric user ID instead of silently returning an unfiltered list', async () => {
  const user = userEvent.setup();
  renderQueryPage(<OperationLogPage />);
  await screen.findByRole('cell', { name: 'alpha' });
  await user.type(screen.getByRole('textbox'), 'not-an-id');
  const requestCount = requests.length;
  await user.click(screen.getByRole('button', { name: '检索' }));
  expect(requests).toHaveLength(requestCount);
  expect(screen.getByRole('alert')).toHaveTextContent(/用户.*ID.*数字/);
});
