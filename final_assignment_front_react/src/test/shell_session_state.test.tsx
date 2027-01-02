import { beforeEach,expect,it,vi } from 'vitest';
import {fireEvent,render,screen} from '@testing-library/react';
import {MemoryRouter,Route,Routes} from 'react-router-dom';
import {useState} from 'react';
import AppShell from '../layouts/AppShell';

const state=vi.hoisted(()=>({auth:{sessionId:'account-A',token:'token-A'}}));
vi.mock('../auth/AuthContext',()=>({useAuth:()=>({auth:state.auth})}));
vi.mock('../components/Header',()=>({default:()=>null}));
vi.mock('../components/Sidebar',()=>({default:()=>null}));
vi.mock('../components/AgentWindow',()=>({default:()=>null}));
vi.mock('../components/HelpDrawer',()=>({default:()=>null}));
function Draft(){const[value,setValue]=useState('');return <input aria-label="private draft" value={value} onChange={e=>setValue(e.target.value)}/>;}
function Page(){return <MemoryRouter><Routes><Route path="/" element={<AppShell/>}><Route index element={<Draft/>}/></Route></Routes></MemoryRouter>;}
beforeEach(()=>{state.auth={sessionId:'account-A',token:'token-A'};});

it('account replacement clears private local page state',()=>{
  const view=render(<Page/>);
  fireEvent.change(screen.getByLabelText('private draft'),{target:{value:'account-A draft'}});
  state.auth={sessionId:'account-B',token:'token-B'};
  view.rerender(<Page/>);
  expect(screen.getByLabelText('private draft')).toHaveValue('');
});

it('same-session token refresh preserves page input',()=>{
  const view=render(<Page/>);
  fireEvent.change(screen.getByLabelText('private draft'),{target:{value:'current draft'}});
  state.auth={sessionId:'account-A',token:'rotated'};
  view.rerender(<Page/>);
  expect(screen.getByLabelText('private draft')).toHaveValue('current draft');
});
