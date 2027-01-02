import { api, generateIdempotencyKey } from './client';
import { API_PATHS } from '../constants/apiPaths';

type Params = Record<string, unknown>;

export function unwrapPayload<T>(payload: unknown): T {
  if (payload && typeof payload === 'object' && 'data' in payload) {
    const data = (payload as { data?: unknown }).data;
    if (data && typeof data === 'object' && 'content' in data && Array.isArray((data as { content?: unknown }).content)) {
      return (data as { content: T }).content;
    }
    return data as T;
  }
  return payload as T;
}
export function unwrapList<T = Record<string, unknown>>(payload: unknown): T[] {
  const value = unwrapPayload<unknown>(payload);
  if (Array.isArray(value)) return value as T[];
  if (value && typeof value === "object" && Array.isArray((value as { content?: unknown }).content)) {
    return (value as { content: T[] }).content;
  }
  return [];
}

export interface PageBody<T = unknown> {
  content: T[];
  total: number;
  page: number;
  size: number;
}

export async function getPage<T>(basePath: string, params: Params): Promise<PageBody<T>> {
  const response = await api.get<unknown>(basePath, { params });
  const page = readPage(response.data);
  if (!page || !page.totalKnown) throw new Error('分页响应格式不正确，请重试');
  return { content: page.content as T[], total: page.total, page: page.page, size: page.size };
}

export class IncompletePaginationError extends Error {
  readonly code = 'INCOMPLETE_PAGINATION';
  constructor(readonly reason: string) {
    super('数据未完整加载，请缩小筛选范围或重试');
    this.name = 'IncompletePaginationError';
  }
}

type ParsedPage = PageBody & { totalKnown: boolean; pageKnown: boolean };
function readPage(payload: unknown): ParsedPage | null {
  if (!payload || typeof payload !== "object") return null;
  const root = payload as { data?: unknown };
  const data = root.data && typeof root.data === "object" && !Array.isArray(root.data) ? root.data : payload;
  if (!data || typeof data !== "object" || Array.isArray(data) || !("content" in data)) return null;
  const page = data as { content?: unknown; total?: unknown; page?: unknown; size?: unknown };
  if (!Array.isArray(page.content)) throw new IncompletePaginationError('invalid-content');
  for (const [name, value] of Object.entries({total:page.total, page:page.page, size:page.size})) {
    if (value !== undefined && (!Number.isInteger(value) || Number(value) < 0)) throw new IncompletePaginationError(`invalid-${name}`);
  }
  return {
    content: page.content,
    total: typeof page.total === 'number' ? page.total : page.content.length,
    page: typeof page.page === "number" ? page.page : 0,
    size: typeof page.size === "number" ? page.size : page.content.length,
    totalKnown: typeof page.total === 'number',
    pageKnown: typeof page.page === 'number',
  };
}

const MAX_PAGE_SIZE = 100;
const MAX_LIST_ROWS = 500;

function hasArrayPagination(basePath: string): boolean {
  return basePath === API_PATHS.APPEALS_MY ||
    /^\/api\/(?:offenses|violations|fines)\/driver\/[^/]+$/.test(basePath) ||
    /^\/api\/vehicles\/drivers\/[^/]+\/(?:records|vehicles)$/.test(basePath);
}

function fullListParams(basePath: string, params: Params, pageSize = MAX_PAGE_SIZE): Params {
  return hasArrayPagination(basePath) ? { ...params, page: params.page ?? 1, size: params.size ?? pageSize } : params;
}

/** Full collections resolve only after completion is proven within finite budgets. */
export async function listAllPages<T = Record<string, unknown>>(
  basePath: string,
  params: Params = {},
  options: { pageSize?: number; maxRows?: number; maxPages?: number } = {}
): Promise<T[]> {
  const requestParams = fullListParams(basePath, params, options.pageSize);
  const response = await api.get<unknown>(basePath, { params: requestParams });
  return collectPages<T>(basePath, requestParams, response.data, options);
}

async function collectPages<T>(basePath: string, params: Params, initial: unknown,
  options: { pageSize?: number; maxRows?: number; maxPages?: number } = {}): Promise<T[]> {
  const pageSize = options.pageSize ?? MAX_PAGE_SIZE;
  const maxRows = options.maxRows ?? MAX_LIST_ROWS;
  const maxPages = options.maxPages ?? 10;
  if (![pageSize,maxRows,maxPages].every(value => Number.isInteger(value) && value > 0)) throw new IncompletePaginationError('invalid-budget');
  const personalAppeals = basePath === API_PATHS.APPEALS_MY;
  const arrayPagination = hasArrayPagination(basePath);
  let raw = initial;
  let body = readPage(raw);
  const initialArray = unwrapPayload<unknown>(raw);
  if (!body && !Array.isArray(initialArray)) throw new IncompletePaginationError('invalid-list');
  // Other bare-array endpoints are complete, non-paginated collections.
  if (!body && !arrayPagination) return initialArray as T[];
  const total = !personalAppeals ? body?.total : undefined;
  if (body && !personalAppeals && !body.totalKnown) throw new IncompletePaginationError('missing-total');
  if (total !== undefined && total > maxRows) throw new IncompletePaginationError('row-budget');
  if (total !== undefined && body?.content.length === total) return body.content as T[];
  let page = body?.pageKnown ? body.page : Number(params.page ?? (arrayPagination ? 1 : 0));
  let requestSize = Number(params.size ?? pageSize);
  let requests = 1;
  const requestPage = async () => {
    if (requests >= maxPages) throw new IncompletePaginationError('page-budget');
    requests++;
    requestSize = pageSize;
    return (await api.get<unknown>(basePath,{params:{...params,page,size:pageSize}})).data;
  };
  if ((body && body.size !== pageSize) ||
      (!body && arrayPagination && Array.isArray(initialArray) && initialArray.length === requestSize && requestSize !== pageSize)) {
    raw = await requestPage(); body = readPage(raw);
  }
  const rows: T[] = [];
  const seen = new Set<string>();
  while (true) {
    const value = body?.content ?? unwrapPayload<unknown>(raw);
    if (!Array.isArray(value)) throw new IncompletePaginationError('invalid-page');
    if (body?.pageKnown && body.page !== page) throw new IncompletePaginationError('repeated-page');
    if (total !== undefined && (!body?.totalKnown || body.total !== total)) throw new IncompletePaginationError('changed-total');
    if (rows.length + value.length > maxRows) throw new IncompletePaginationError('row-budget');
    if (value.length) {
      const fingerprint = JSON.stringify(value);
      if (seen.has(fingerprint)) throw new IncompletePaginationError('repeated-content');
      seen.add(fingerprint);
    }
    rows.push(...value as T[]);
    if (total !== undefined) {
      if (rows.length > total || (!value.length && rows.length < total)) throw new IncompletePaginationError('contradictory-total');
      if (rows.length === total) return rows;
    } else {
      const effectiveSize = body && body.size > 0 ? body.size : requestSize;
      if (value.length < effectiveSize || (!body && value.length > effectiveSize)) return rows;
    }
    page++;
    raw = await requestPage();
    body = readPage(raw);
  }
}

export async function listEntities<T = unknown[]>(basePath: string, params?: Params): Promise<T> {
  const explicitWindow = Boolean(params && ("page" in params || "size" in params));
  const requestParams = explicitWindow ? params : fullListParams(basePath, params || {});
  const response = await api.get<unknown>(basePath, { params: requestParams });
  const first = readPage(response.data);
  if (explicitWindow) return (first?.content ?? unwrapPayload<T>(response.data)) as T;
  return await collectPages(basePath, requestParams || {}, response.data) as T;
}

export async function getEntity<T = unknown>(basePath: string, id: string | number): Promise<T> {
  const response = await api.get<T>(`${basePath}/${id}`);
  return unwrapPayload<T>(response.data);
}

export async function createEntity<T = unknown>(basePath: string, payload: unknown): Promise<T> {
  const response = await api.post<T>(basePath, payload, {
    headers: {
      'Idempotency-Key': generateIdempotencyKey(),
    },
  });
  return unwrapPayload<T>(response.data);
}

export async function updateEntity<T = unknown>(
  basePath: string,
  id: string | number,
  payload: unknown
): Promise<T> {
  const response = await api.put<T>(`${basePath}/${id}`, payload, {
    headers: {
      'Idempotency-Key': generateIdempotencyKey(),
    },
  });
  return unwrapPayload<T>(response.data);
}

export async function deleteEntity<T = unknown>(basePath: string, id: string | number): Promise<T> {
  const response = await api.delete<T>(`${basePath}/${id}`);
  return unwrapPayload<T>(response.data);
}

export async function postWithIdempotency<T = unknown>(url: string, payload: unknown): Promise<T> {
  const response = await api.post<T>(url, payload, {
    headers: {
      'Idempotency-Key': generateIdempotencyKey(),
    },
  });
  return unwrapPayload<T>(response.data);
}

export async function putWithIdempotency<T = unknown>(url: string, payload: unknown): Promise<T> {
  const response = await api.put<T>(url, payload, {
    headers: {
      'Idempotency-Key': generateIdempotencyKey(),
    },
  });
  return unwrapPayload<T>(response.data);
}
