import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import DataTable from '../components/DataTable';

const columns = [{ key: 'plate', label: '号牌号码' }];
const rows = [{ id: 1, plate: '沪A12345' }];

describe('record detail actions', () => {
  it('offers a native keyboard action when details were only available by row click', async () => {
    const viewed: unknown[] = [];
    render(<DataTable columns={columns} rows={rows} onRowClick={(row) => viewed.push(row.id)} />);
    const button = screen.getByRole('button', { name: '详情' });
    button.focus();
    await userEvent.setup().keyboard('{Enter}');
    expect(viewed).toEqual([1]);
  });

  it('keeps an explicit detail action separate from the row click callback', async () => {
    const events: string[] = [];
    render(<DataTable columns={columns} rows={rows} onView={() => events.push('view')} onRowClick={() => events.push('row')} />);
    await userEvent.setup().click(screen.getByRole('button', { name: '详情' }));
    expect(events).toEqual(['view']);
  });

  it('does not dispatch mutation actions while the owning page is busy', async () => {
    const events: string[] = [];
    render(<DataTable columns={columns} rows={rows} onEdit={() => events.push('edit')} onDelete={() => events.push('delete')} actionsDisabled />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: '编辑' }));
    await user.click(screen.getByRole('button', { name: '删除' }));
    expect(events).toEqual([]);
    expect(screen.getByRole('button', { name: '删除' })).toBeDisabled();
  });
});
