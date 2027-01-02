import { expect,it,vi } from 'vitest';
import { screen } from '@testing-library/react';
import { api } from '../api/client';
import VehicleManagementPage from '../pages/user/VehicleManagementPage';
import {renderQueryPage} from './queryTestUtils';

vi.mock('../auth/AuthContext',()=>({useAuth:()=>({auth:{roles:['USER'],userName:'synthetic'}})}));
vi.mock('../api/profile',()=>({getCurrentProfile:vi.fn().mockResolvedValue({driverId:7})}));
vi.mock('../hooks/useAgentPrefill',()=>({useAgentPrefill:()=>null,hasPlatePrefill:()=>false}));

it('an incomplete owned vehicle collection must display an error',async()=>{
  vi.spyOn(api,'get').mockResolvedValue({data:{content:[{vehicleId:1}],total:550,page:1,size:100}} as never);
  renderQueryPage(<VehicleManagementPage/>);
  expect(await screen.findByText(/列表没有加载成功/)).toBeInTheDocument();
});
