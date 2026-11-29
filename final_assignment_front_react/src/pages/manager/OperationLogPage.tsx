/**
 * 操作日志页，对齐 Flutter OperationLogPage。
 * 字段下拉检索（用户ID/操作结果/时间范围）+ 服务端检索端点。
 * time-range 调用 /api/logs/operation/search/time-range（对齐 Flutter 的 endTime +1 天）。
 */
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import PageLayout from '../../components/PageLayout';
import DataTable from '../../components/DataTable';
import SearchFilterBar, { type SearchTypeOption } from '../../components/SearchFilterBar';
import ErrorStateView from '../../components/ErrorStateView';
import {
  listOperationLogs,
  searchOperationLogsByUser,
  searchOperationLogsByResult,
  searchOperationLogsByTimeRange,
  type OperationLog,
} from '../../api/logSearch';
import { buildColumns } from '../../utils/buildColumns';
import { getErrorMessage } from '../../utils/errorMessages';
import { toLocalDateEnd, toLocalDateStart } from '../../utils/format';
import type { EntityField } from '../../config/entityTypes';
import { useSubmittedSearch } from '../../hooks/useSubmittedSearch';

const SEARCH_OPTIONS: SearchTypeOption[] = [
  { value: 'userId', label: '按用户ID', hint: '精确匹配用户 ID（数字）' },
  { value: 'operationResult', label: '按操作结果', hint: '例如 Success / Failed / Exception' },
  { value: 'time-range', label: '按时间范围', hint: '选择操作时间范围' },
];

const LOG_FIELDS: Array<EntityField & { key?: string }> = [
  { name: 'logId', key: 'logId', label: '日志ID' },
  { name: 'operationType', key: 'operationType', label: '操作类型' },
  { name: 'operationModule', key: 'operationModule', label: '模块' },
  { name: 'operationFunction', key: 'operationFunction', label: '功能' },
  { name: 'operationContent', key: 'operationContent', label: '操作内容' },
  { name: 'operationTime', key: 'operationTime', label: '操作时间', type: 'DateTime' },
  { name: 'username', key: 'username', label: '用户' },
  { name: 'requestMethod', key: 'requestMethod', label: '方法' },
  { name: 'requestUrl', key: 'requestUrl', label: 'URL' },
  { name: 'requestIp', key: 'requestIp', label: 'IP' },
  { name: 'operationResult', key: 'operationResult', label: '结果' },
  { name: 'errorMessage', key: 'errorMessage', label: '错误信息' },
  { name: 'executionTime', key: 'executionTime', label: '耗时(ms)', type: 'int' },
];

interface SearchState {
  type: string;
  text: string;
  startDate: string;
  endDate: string;
  submitted: boolean;
}

const EMPTY_SEARCH: SearchState = {
  type: 'userId',
  text: '',
  startDate: '',
  endDate: '',
  submitted: false,
};

export default function OperationLogPage() {
  const columns = useMemo(() => buildColumns(LOG_FIELDS), []);
  const { search, setSearch, appliedSearch, submit, clear, changeType } = useSubmittedSearch(EMPTY_SEARCH);
  const [searchError, setSearchError] = useState('');

  const query = useQuery<OperationLog[]>({
    queryKey: ['operationLogs', appliedSearch.type, appliedSearch.text, appliedSearch.startDate, appliedSearch.endDate, appliedSearch.submitted],
    queryFn: async () => {
      if (!appliedSearch.submitted) return listOperationLogs();
      if (appliedSearch.type === 'userId' && appliedSearch.text) {
        return searchOperationLogsByUser(appliedSearch.text);
      }
      if (appliedSearch.type === 'operationResult' && appliedSearch.text) {
        return searchOperationLogsByResult(appliedSearch.text);
      }
      if (appliedSearch.type === 'time-range' && appliedSearch.startDate && appliedSearch.endDate) {
        // 后端 LocalDateTime.parse 要求秒级本地时间，结束日取 23:59:59 纳入整天
        return searchOperationLogsByTimeRange(
          toLocalDateStart(appliedSearch.startDate),
          toLocalDateEnd(appliedSearch.endDate)
        );
      }
      return listOperationLogs();
    },
  });

  const handleSearch = () => {
    if (search.type === 'userId' && search.text.trim() && !/^\d+$/.test(search.text.trim())) {
      setSearchError('用户 ID 只能包含数字。');
      return;
    }
    setSearchError('');
    submit(() => query.refetch());
  };

  const rows = (query.data || []).map((item) => item as unknown as Record<string, unknown>);

  return (
    <PageLayout title="操作日志" subtitle="后台操作与审计追踪">
      <div className="panel">
        <SearchFilterBar
          options={SEARCH_OPTIONS}
          selectedType={search.type}
          onTypeChange={(type) => { setSearchError(''); changeType(type); }}
          textValue={search.text}
          hasAppliedFilter={appliedSearch.submitted && Boolean(appliedSearch.text || appliedSearch.startDate || appliedSearch.endDate)}
          onTextChange={(value) => { setSearchError(''); setSearch((prev) => ({ ...prev, text: value })); }}
          startDate={search.startDate}
          endDate={search.endDate}
          onStartDateChange={(value) => setSearch((prev) => ({ ...prev, startDate: value }))}
          onEndDateChange={(value) => setSearch((prev) => ({ ...prev, endDate: value }))}
          onSearch={handleSearch}
          onClear={() => { setSearchError(''); clear(); }}
        />
        {searchError ? <p className="form-error" role="alert">{searchError}</p> : null}
      </div>

      {query.isError ? (
        <ErrorStateView message={getErrorMessage(query.error)} onRetry={() => query.refetch()} />
      ) : null}
      {query.isFetching ? <div className="placeholder" role="status">检索中...</div> : null}

      {!query.isLoading && !query.isError ? <DataTable columns={columns} rows={rows} idField="logId" /> : null}
    </PageLayout>
  );
}
