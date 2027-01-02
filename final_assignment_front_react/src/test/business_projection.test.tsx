import { afterEach, expect, it, vi } from 'vitest';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router-dom';
import { type ReactNode } from 'react';
import { api } from '../api/client';
import { useUserDashboardMetrics } from '../hooks/useUserDashboard';
import { useUserAppeals } from '../hooks/useUserAppeals';
import CrudPage from '../pages/shared/CrudPage';
import { type EntityConfig } from '../config/entityTypes';

afterEach(() => vi.restoreAllMocks());
function wrapper(client: QueryClient) {
  return ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}><MemoryRouter>{children}</MemoryRouter></QueryClientProvider>;
}

it('R4: an Unpaid fine must count as awaiting payment', async () => {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  vi.spyOn(api, 'get').mockImplementation(async url => ({ data: String(url).includes('/fines/')
    ? [{ fineId: 1, paymentStatus: 'Unpaid', fineAmount: 100, unpaidAmount: 100 }] : [] }) as never);
  const { result } = renderHook(() => useUserDashboardMetrics(7), { wrapper: wrapper(client) });
  await waitFor(() => expect(result.current.isLoading).toBe(false));
  console.info('R4_FACTS', JSON.stringify({ fineRecords: client.getQueryData(['userFines', 7]), unpaidCount: result.current.metrics.unpaidFines }));
  expect(result.current.metrics.unpaidFines).toBe(1);
});

it('R5: a successful command must refresh the externally supplied appeal query', async () => {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const rows = [{ appealId: 1, appealReason: 'original appeal' }];
  const get = vi.spyOn(api, 'get').mockImplementation(async () => ({ data: rows.map(row => ({ ...row })) }) as never);
  const post = vi.spyOn(api, 'post').mockImplementation(async (_, payload) => {
    const row = { appealId: 2, appealReason: (payload as { appealReason: string }).appealReason };
    rows.push(row);
    return { data: row } as never;
  });
  function Page() {
    const queryResult = useUserAppeals();
    const config: EntityConfig = { key: 'appeals', label: '申诉', basePath: '/api/appeals', idField: 'appealId',
      displayFields: ['appealReason'], editableFields: ['appealReason'], queryResult,
      fields: [{ name: 'appealReason', type: 'String', label: '申诉理由' }] };
    return <CrudPage config={config} />;
  }
  const Wrapper = wrapper(client);
  render(<Wrapper><Page /></Wrapper>);
  await screen.findByText('original appeal');
  fireEvent.click(screen.getByRole('button', { name: /^新增$/ }));
  const modal = within(screen.getByRole('dialog'));
  fireEvent.change(modal.getByRole('textbox', { name: '申诉理由' }), { target: { value: 'new appeal' } });
  fireEvent.click(modal.getByRole('button', { name: /^保存$/ }));
  await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
  await act(async () => { await Promise.resolve(); });
  console.info('R5_FACTS', JSON.stringify({ serverRows: rows.length, displayedRows: (client.getQueryData(['userAppeals', 'my']) as unknown[]).length, reads: get.mock.calls.length }));
  expect(client.getQueryData(['userAppeals', 'my'])).toHaveLength(2);
});
