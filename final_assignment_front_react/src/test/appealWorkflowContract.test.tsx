import {describe,it,expect,vi} from 'vitest';
import {act,renderHook,waitFor} from '@testing-library/react';
import {QueryClient,QueryClientProvider} from '@tanstack/react-query';
import {useAppealManagement} from '../hooks/useAppealManagement';
import * as entities from '../api/entities';
vi.mock('../api/entities',()=>({listEntities:vi.fn(),getPage:vi.fn(),postWithIdempotency:vi.fn()}));
describe('appeal workflow contract',()=>{
  it('includes appeal on the twenty-first offense',async()=>{
    const offenses=Array.from({length:21},(_,i)=>({offenseId:i+1}));
    vi.mocked(entities.getPage).mockResolvedValue({content:[{appealId:9,offenseId:21}],total:1,page:1,size:50});
    vi.mocked(entities.listEntities).mockImplementation(async(path,params)=>{
      if(path==='/api/offenses') return offenses as never;
      if(path==='/api/appeals'&&params?.offenseId===21) return [{appealId:9,offenseId:21}] as never;
      if(path==='/api/appeals'&&!params?.offenseId) return [{appealId:9,offenseId:21}] as never;
      return [] as never;
    });
    const client=new QueryClient({defaultOptions:{queries:{retry:false}}});
    const {result}=renderHook(()=>useAppealManagement(),{wrapper:({children})=><QueryClientProvider client={client}>{children}</QueryClientProvider>});
    await waitFor(()=>expect(result.current.isLoading).toBe(false));
    expect(result.current.data.map(row=>row.appealId)).toContain(9);
  });
  it('keeps server totals and loads the next fifty appeals',async()=>{
    vi.mocked(entities.getPage).mockImplementation(async (_path, params) => ({
      content:[{appealId:params.page===1?1:51,offenseId:900}],total:76,page:Number(params.page),size:50,
    }) as never);
    const client=new QueryClient({defaultOptions:{queries:{retry:false}}});
    const {result}=renderHook(()=>useAppealManagement(),{wrapper:({children})=><QueryClientProvider client={client}>{children}</QueryClientProvider>});
    await waitFor(()=>expect(result.current.total).toBe(76));
    act(()=>result.current.setPage(2));
    await waitFor(()=>expect(result.current.data[0]?.appealId).toBe(51));
    expect(entities.getPage).toHaveBeenLastCalledWith('/api/appeals/page',{page:2,size:50,search:''});
  });
  it('starts review before approving an unprocessed appeal',async()=>{
    vi.mocked(entities.getPage).mockResolvedValue({content:[],total:0,page:1,size:50});
    vi.mocked(entities.postWithIdempotency).mockResolvedValue({appealId:9});
    const client=new QueryClient({defaultOptions:{queries:{retry:false}}});
    const {result}=renderHook(()=>useAppealManagement(),{wrapper:({children})=><QueryClientProvider client={client}>{children}</QueryClientProvider>});
    await act(async()=>result.current.approve({appealId:9,offenseId:21,processStatus:'Unprocessed'}));
    const calls=vi.mocked(entities.postWithIdempotency).mock.calls;
    expect(calls.slice(-2).map(call=>call[0])).toEqual([
      '/api/workflow/appeals/9/events/START_REVIEW','/api/workflow/appeals/9/events/APPROVE',
    ]);
  });
  it('retries the final action after review succeeded',async()=>{
    vi.mocked(entities.getPage).mockResolvedValue({content:[],total:0,page:1,size:50});
    const posted=vi.mocked(entities.postWithIdempotency);
    posted.mockReset();
    posted.mockResolvedValueOnce({appealId:9,processStatus:'Under_Review'})
      .mockRejectedValueOnce(new Error('network interrupted'))
      .mockResolvedValue({appealId:9,processStatus:'Approved'});
    const client=new QueryClient({defaultOptions:{queries:{retry:false}}});
    const {result}=renderHook(()=>useAppealManagement(),{wrapper:({children})=><QueryClientProvider client={client}>{children}</QueryClientProvider>});
    const row={appealId:9,offenseId:21,processStatus:'Unprocessed'};
    await act(async()=>{await expect(result.current.approve(row)).rejects.toThrow('network interrupted');});
    await act(async()=>{await result.current.approve(row);});
    expect(posted.mock.calls.map(call=>call[0])).toEqual([
      '/api/workflow/appeals/9/events/START_REVIEW', '/api/workflow/appeals/9/events/APPROVE',
      '/api/workflow/appeals/9/events/APPROVE',
    ]);
  });
});
