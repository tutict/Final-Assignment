import { AxiosError } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { api } from '../api/client';
import RequestHistoryPage from '../pages/manager/RequestHistoryPage';
import { renderQueryPage } from './queryTestUtils';

const originalAdapter = api.defaults.adapter;
const requests: Array<{ url: string; params: Record<string, unknown> }> = [];
let detailFails = false;
const records = Array.from({ length: 20 }, (_, index) => ({
  id: index + 1, idempotencyKey: 'submitted-key', requestMethod: 'GET', requestUrl: '/api/vehicles', businessType: 'vehicle', businessId: index + 1, businessStatus: 'SUCCESS', userId: 1, requestIp: '127.0.0.1', createdTime: '2026-11-29T09:00:00', modifiedTime: '2026-11-29T09:00:00', requestParams: '{}',
}));
beforeEach(() => {
  requests.length = 0;
  detailFails = false;
  api.defaults.adapter = async (config) => {
    const url = config.url || '';
    requests.push({ url, params: config.params || {} });
    if (url === '/api/system/logs/requests/1' && detailFails) throw new AxiosError('Connection failed', 'ERR_NETWORK', config);
    return { data: url.includes('/search/') ? records : records[0], status: 200, statusText: 'OK', headers: {}, config };
  };
});
afterEach(() => { api.defaults.adapter = originalAdapter; });

describe('request history query ownership', () => {
  it('uses the submitted filter for pagination while a different draft is being edited', async () => {
    const user = userEvent.setup();
    renderQueryPage(<RequestHistoryPage />);
    await user.type(screen.getByRole('textbox'), 'submitted-key');
    await user.click(screen.getByRole('button', { name: '检索' }));
    await screen.findByRole('button', { name: '下一页' });
    await user.clear(screen.getByRole('textbox'));
    await user.type(screen.getByRole('textbox'), 'draft-key');
    await user.click(screen.getByRole('button', { name: '下一页' }));
    await waitFor(() => expect(requests).toHaveLength(2));
    expect(requests[1].params).toEqual({ key: 'submitted-key', page: 2, size: 20 });
    expect(screen.getByRole('textbox')).toHaveValue('draft-key');
  });

  it('does not dispatch Enter used to compose Chinese input', async () => {
    renderQueryPage(<RequestHistoryPage />);
    const input = screen.getByRole('textbox');
    fireEvent.change(input, { target: { value: '测试' } });
    await act(async () => {
      fireEvent.keyDown(input, { key: 'Enter', isComposing: true, keyCode: 229 });
    });
    expect(requests).toEqual([]);
  });

  it('can reset a submitted query after its input draft is manually emptied', async () => {
    const user = userEvent.setup();
    renderQueryPage(<RequestHistoryPage />);
    await user.type(screen.getByRole('textbox'), 'submitted-key');
    await user.click(screen.getByRole('button', { name: '检索' }));
    await screen.findByRole('button', { name: '下一页' });
    await user.clear(screen.getByRole('textbox'));
    expect(screen.getByRole('button', { name: '清空' })).toBeEnabled();
    await user.click(screen.getByRole('button', { name: '清空' }));
    expect(screen.queryByRole('button', { name: '下一页' })).not.toBeInTheDocument();
    expect(screen.getByText('选择检索字段并输入条件后，点击检索。')).toBeInTheDocument();
  });

  it('rejects a reversed date range before issuing a request', async () => {
    const user = userEvent.setup();
    renderQueryPage(<RequestHistoryPage />);
    await user.selectOptions(screen.getByRole('combobox'), 'time-range');
    fireEvent.change(screen.getByLabelText('开始日期'), { target: { value: '2026-11-29' } });
    fireEvent.change(screen.getByLabelText('结束日期'), { target: { value: '2026-11-28' } });
    await user.click(screen.getByRole('button', { name: '检索' }));
    expect(requests).toEqual([]);
    expect(screen.getByRole('alert')).toHaveTextContent(/结束日期.*开始日期/);
  });

  it('shows a recoverable error when loading request details fails', async () => {
    const user = userEvent.setup();
    renderQueryPage(<RequestHistoryPage />);
    await user.type(screen.getByRole('textbox'), 'submitted-key');
    await user.click(screen.getByRole('button', { name: '检索' }));
    detailFails = true;
    await user.click((await screen.findAllByRole('button', { name: '详情' }))[0]);
    expect(await screen.findByText('加载详情失败')).toBeInTheDocument();
    detailFails = false;
    await user.click(screen.getByRole('button', { name: '重试' }));
    expect(await screen.findByText('请求参数')).toBeInTheDocument();
    expect(screen.queryByText('加载详情失败')).not.toBeInTheDocument();
  });
});
