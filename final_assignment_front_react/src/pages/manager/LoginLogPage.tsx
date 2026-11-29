/**
 * 登录日志页，对齐 Flutter LoginLogPage。
 * 字段下拉检索（用户名/登录结果/时间范围）+ 服务端检索端点。
 * 时间范围为空时退回全量列表 + 客户端过滤（对齐 Flutter _applyFilters）。
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import PageLayout from '../../components/PageLayout';
import DataTable from '../../components/DataTable';
import SearchFilterBar, { type SearchTypeOption } from '../../components/SearchFilterBar';
import ErrorStateView from '../../components/ErrorStateView';
import {
  listLoginLogs,
  searchLoginLogsByUsername,
  searchLoginLogsByResult,
  searchLoginLogsByTimeRange,
  type LoginLog,
} from '../../api/logSearch';
import { buildColumns } from '../../utils/buildColumns';
import { getErrorMessage } from '../../utils/errorMessages';
import { toLocalDateEnd, toLocalDateStart } from '../../utils/format';
import type { EntityField } from '../../config/entityTypes';
import { useSubmittedSearch } from '../../hooks/useSubmittedSearch';

const SEARCH_OPTIONS: SearchTypeOption[] = [
  { value: 'username', label: '按用户名', hint: '前缀匹配用户名' },
  { value: 'result', label: '按登录结果', hint: '例如 Success / Failed / Locked' },
  { value: 'time-range', label: '按时间范围', hint: '选择登录时间范围' },
];

const LOG_FIELDS: Array<EntityField & { key?: string }> = [
  { name: 'logId', key: 'logId', label: '日志ID' },
  { name: 'username', key: 'username', label: '用户名' },
  { name: 'loginTime', key: 'loginTime', label: '登录时间', type: 'DateTime' },
  { name: 'logoutTime', key: 'logoutTime', label: '登出时间', type: 'DateTime' },
  { name: 'loginResult', key: 'loginResult', label: '结果' },
  { name: 'failureReason', key: 'failureReason', label: '失败原因' },
  { name: 'loginIp', key: 'loginIp', label: 'IP' },
  { name: 'loginLocation', key: 'loginLocation', label: '位置' },
  { name: 'browserType', key: 'browserType', label: '浏览器' },
  { name: 'osType', key: 'osType', label: '系统' },
  { name: 'deviceType', key: 'deviceType', label: '设备' },
];

interface SearchState {
  type: string;
  text: string;
  startDate: string;
  endDate: string;
  submitted: boolean;
}

const EMPTY_SEARCH: SearchState = {
  type: 'username',
  text: '',
  startDate: '',
  endDate: '',
  submitted: false,
};

export default function LoginLogPage() {
  const columns = useMemo(() => buildColumns(LOG_FIELDS), []);
  const { search, setSearch, appliedSearch, submit, clear, changeType } = useSubmittedSearch(EMPTY_SEARCH);

  const query = useQuery<LoginLog[]>({
    queryKey: ['loginLogs', appliedSearch.type, appliedSearch.text, appliedSearch.startDate, appliedSearch.endDate, appliedSearch.submitted],
    queryFn: async () => {
      if (!appliedSearch.submitted) return listLoginLogs();
      if (appliedSearch.type === 'username' && appliedSearch.text) {
        return searchLoginLogsByUsername(appliedSearch.text);
      }
      if (appliedSearch.type === 'result' && appliedSearch.text) {
        return searchLoginLogsByResult(appliedSearch.text);
      }
      if (appliedSearch.type === 'time-range' && appliedSearch.startDate && appliedSearch.endDate) {
        // 后端 LocalDateTime.parse 要求秒级本地时间，结束日取 23:59:59 纳入整天
        return searchLoginLogsByTimeRange(
          toLocalDateStart(appliedSearch.startDate),
          toLocalDateEnd(appliedSearch.endDate)
        );
      }
      return listLoginLogs();
    },
  });

  const handleSearch = () => submit(() => query.refetch());

  const rows = (query.data || []).map((item) => item as unknown as Record<string, unknown>);

  return (
    <PageLayout title="登录日志" subtitle="用户登录、登出与失败记录">
      <div className="panel">
        <SearchFilterBar
          options={SEARCH_OPTIONS}
          selectedType={search.type}
          onTypeChange={changeType}
          textValue={search.text}
          hasAppliedFilter={appliedSearch.submitted && Boolean(appliedSearch.text || appliedSearch.startDate || appliedSearch.endDate)}
          onTextChange={(value) => setSearch((prev) => ({ ...prev, text: value }))}
          startDate={search.startDate}
          endDate={search.endDate}
          onStartDateChange={(value) => setSearch((prev) => ({ ...prev, startDate: value }))}
          onEndDateChange={(value) => setSearch((prev) => ({ ...prev, endDate: value }))}
          onSearch={handleSearch}
          onClear={clear}
        />
      </div>

      {query.isError ? (
        <ErrorStateView message={getErrorMessage(query.error)} onRetry={() => query.refetch()} />
      ) : null}
      {query.isFetching ? <div className="placeholder" role="status">检索中...</div> : null}

      {!query.isLoading && !query.isError ? <DataTable columns={columns} rows={rows} idField="logId" /> : null}
    </PageLayout>
  );
}
