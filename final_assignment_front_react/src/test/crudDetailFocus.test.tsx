import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import CrudPage from '../pages/shared/CrudPage';
import { renderQueryPage } from './queryTestUtils';

describe('inline record detail focus', () => {
  it('moves focus to the opened record and returns to its detail action on close', async () => {
    renderQueryPage(<CrudPage config={{
      key: 'focus-records', label: '车辆信息', basePath: '/api/vehicles', idField: 'vehicleId',
      fields: [{ name: 'licensePlate', type: 'String', label: '车牌号' }], displayFields: ['licensePlate'], editableFields: [],
      list: async () => [{ vehicleId: 1, licensePlate: '沪A12345' }],
    }} />);
    const user = userEvent.setup();
    const trigger = await screen.findByRole('button', { name: '详情' });
    await user.click(trigger);
    expect(screen.getByRole('complementary', { name: '记录详情' })).toHaveFocus();
    await user.click(screen.getByRole('button', { name: '关闭' }));
    expect(trigger).toHaveFocus();
  });
});
