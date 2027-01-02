import { afterEach, expect, it, vi } from 'vitest';
import { api } from '../api/client';
import { listAllPages, listEntities } from '../api/entities';

afterEach(() => vi.restoreAllMocks());

it('R2a: all-page loading must not silently return 500 of 550 rows', async () => {
  const rows = Array.from({ length: 550 }, (_, id) => ({ id }));
  vi.spyOn(api, 'get').mockImplementation(async (_, options) => {
    const page = Number((options?.params as {page?:number})?.page ?? 1);
    const size = Number((options?.params as {size?:number})?.size ?? 100);
    return { data: { content: rows.slice((page - 1) * size, page * size), total: 550, page, size } } as never;
  });
  await expect(listAllPages('/audit-list', { page: 1, size: 100 })).rejects.toMatchObject({ code: 'INCOMPLETE_PAGINATION' });
});

it('owned bare-array endpoints request an explicit initial page size',async()=>{
  const rows=Array.from({length:105},(_,id)=>({id}));
  const get=vi.spyOn(api,'get').mockImplementation(async (_,config)=>{
    const params=config?.params as {page:number;size:number};
    return {data:rows.slice((params.page-1)*params.size,params.page*params.size)} as never;
  });
  await expect(listAllPages('/api/vehicles/drivers/7/records')).resolves.toHaveLength(105);
  expect(get.mock.calls[0][1]?.params).toMatchObject({page:1,size:100});
});

it('accepts a complete collection exactly at the row budget', async () => {
  const rows = [{id:1},{id:2},{id:3},{id:4}];
  vi.spyOn(api,'get').mockImplementation(async (_,config) => {
    const page=Number((config?.params as {page?:number})?.page ?? 1);
    return {data:{content:rows.slice((page-1)*2,page*2),total:4,page,size:2}} as never;
  });
  await expect(listAllPages('/exact',{page:1,size:2},{pageSize:2,maxRows:4})).resolves.toEqual(rows);
});

it.each(['repeated','empty','changed','malformed'])('rejects a %s continuation page', async kind => {
  const get=vi.spyOn(api,'get').mockResolvedValueOnce({data:{content:[{id:1}],total:2,page:1,size:1}} as never);
  const next=kind==='repeated'?{content:[{id:1}],total:2,page:1,size:1}
    :kind==='empty'?{content:[],total:2,page:2,size:1}
    :kind==='changed'?{content:[{id:2}],total:3,page:2,size:1}
    :{content:'corrupted',total:2,page:2,size:1};
  get.mockResolvedValueOnce({data:next} as never);
  await expect(listAllPages('/bad',{page:1,size:1},{pageSize:1})).rejects.toMatchObject({code:'INCOMPLETE_PAGINATION'});
});

it('reports a page budget instead of resolving a partial list', async () => {
  vi.spyOn(api,'get').mockImplementation(async (_,config) => {
    const page=Number((config?.params as {page?:number})?.page ?? 1);
    return {data:{content:[{id:page}],total:3,page,size:1}} as never;
  });
  await expect(listAllPages('/budget',{page:1,size:1},{pageSize:1,maxPages:2})).rejects.toMatchObject({code:'INCOMPLETE_PAGINATION',reason:'page-budget'});
});

it('collects personal bare-array pages without trusting a current-page total', async () => {
  const rows=Array.from({length:105},(_,id)=>({id}));
  vi.spyOn(api,'get').mockImplementation(async (_,config)=> {
    const page=Number((config?.params as {page?:number})?.page ?? 1);
    return {data:rows.slice((page-1)*100,page*100)} as never;
  });
  await expect(listAllPages('/api/appeals/my',{page:1,size:100})).resolves.toEqual(rows);
});

it('ignores the personal envelope total that describes only the current page', async () => {
  vi.spyOn(api,'get').mockResolvedValueOnce({data:{data:{content:[{id:1},{id:2}],total:2,page:1,size:2}}} as never)
    .mockResolvedValueOnce({data:{data:{content:[{id:3}],total:1,page:2,size:2}}} as never);
  await expect(listAllPages('/api/appeals/my',{page:1,size:2},{pageSize:2})).resolves.toHaveLength(3);
});

it('R2b: entity loading must respect the server page size', async () => {
  const rows = Array.from({ length: 45 }, (_, id) => ({ id }));
  const get = vi.spyOn(api, 'get').mockImplementation(async (_, options) => {
    const page = Number((options?.params as {page?:number})?.page ?? 1);
    return { data: { content: rows.slice((page - 1) * 20, page * 20), total: 45, page, size: 20 } } as never;
  });
  const result = await listEntities<unknown[]>('/audit-clamped-list');
  console.info('R2b_FACTS', JSON.stringify({ total: 45, returned: result.length, requests: get.mock.calls.length }));
  expect(result).toHaveLength(45);
});

it.each(['/api/offenses/driver/7','/api/fines/driver/7','/api/vehicles/drivers/7/records'])('collects105 records from paginated bare arrays at %s',async path=>{
  const rows=Array.from({length:105},(_,id)=>({id}));
  vi.spyOn(api,'get').mockImplementation(async (_,config)=>{
    const params=config?.params as {page?:number;size?:number};
    const page=Number(params?.page??1),size=Number(params?.size??100);
    return {data:{data:rows.slice((page-1)*size,page*size)}} as never;
  });
  await expect(listAllPages(path,{page:1,size:100})).resolves.toHaveLength(105);
});
