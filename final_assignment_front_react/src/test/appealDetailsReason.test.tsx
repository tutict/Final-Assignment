import {afterEach,it,expect} from 'vitest';
import {screen} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {api} from '../api/client';
import AppealManagementPage from '../pages/manager/AppealManagementPage';
import {renderQueryPage} from './queryTestUtils';
const original=api.defaults.adapter;
afterEach(()=>{api.defaults.adapter=original;});
it('shows the persisted rejection reason when opening a rejected appeal',async()=>{
  api.defaults.adapter=async config=>({
    data:{content:[{appealId:360,offenseId:91,appellantName:'QA',appealReason:'QA appeal',
      processStatus:'Rejected',rejectionReason:'已保存的驳回原因'}],total:1,page:1,size:50},
    status:200,statusText:'OK',headers:{},config,
  });
  renderQueryPage(<AppealManagementPage/>);
  const user=userEvent.setup();
  await user.click(await screen.findByRole('button',{name:'详情'}));
  expect(screen.getByRole('textbox',{name:'驳回原因'})).toHaveValue('已保存的驳回原因');
});
