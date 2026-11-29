/**
 * 日志检索筛选条，对齐 Flutter SearchFilterBar。
 * 支持字段下拉（搜索类型）+ 文本输入 + 日期范围（time-range 时显示）。
 * time-range 时禁用文本输入，仅用起止日期。
 */
import { useId, useRef, useState, type ReactNode } from 'react';

export interface SearchTypeOption {
  value: string;
  label: string;
  hint: string;
}

interface SearchFilterBarProps {
  options: SearchTypeOption[];
  selectedType: string;
  onTypeChange: (type: string) => void;
  textValue: string;
  onTextChange: (value: string) => void;
  startDate: string;
  endDate: string;
  onStartDateChange: (value: string) => void;
  onEndDateChange: (value: string) => void;
  onSearch: () => void;
  onClear: () => void;
  actions?: ReactNode;
  requireDateRange?: boolean;
  hasAppliedFilter?: boolean;
}

const TIME_RANGE = 'time-range';

export default function SearchFilterBar({
  options,
  selectedType,
  onTypeChange,
  textValue,
  onTextChange,
  startDate,
  endDate,
  onStartDateChange,
  onEndDateChange,
  onSearch,
  onClear,
  actions,
  requireDateRange = false,
  hasAppliedFilter = false,
}: SearchFilterBarProps) {
  const composing = useRef(false);
  const [attemptedSearch, setAttemptedSearch] = useState(false);
  const errorId = useId();
  const isTimeRange = selectedType === TIME_RANGE;
  const hasFilter = hasAppliedFilter || Boolean(textValue.trim()) || Boolean(startDate) || Boolean(endDate);
  const option = options.find((item) => item.value === selectedType);
  const rangeError = !isTimeRange ? ''
    : (requireDateRange || Boolean(startDate) || Boolean(endDate)) && (!startDate || !endDate)
      ? '请同时选择开始日期和结束日期。'
      : startDate && endDate && endDate < startDate
        ? '结束日期不能早于开始日期。'
        : '';
  const showRangeError = attemptedSearch && Boolean(rangeError);
  const search = () => {
    setAttemptedSearch(true);
    if (!rangeError) onSearch();
  };

  return (
    <div className="search-filter-bar">
      <select
        value={selectedType}
        onChange={(event) => {
          setAttemptedSearch(false);
          onTypeChange(event.target.value);
        }}
        aria-label="检索字段"
      >
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>

      {isTimeRange ? (
        <div className="search-date-range">
          <input
            type="date"
            value={startDate}
            onChange={(event) => onStartDateChange(event.target.value)}
            aria-label="开始日期"
            max={endDate || undefined}
            aria-invalid={showRangeError || undefined}
            aria-describedby={showRangeError ? errorId : undefined}
          />
          <span>至</span>
          <input
            type="date"
            value={endDate}
            onChange={(event) => onEndDateChange(event.target.value)}
            aria-label="结束日期"
            min={startDate || undefined}
            aria-invalid={showRangeError || undefined}
            aria-describedby={showRangeError ? errorId : undefined}
          />
        </div>
      ) : (
        <input
          type="text"
          value={textValue}
          placeholder={option?.hint || '输入检索值'}
          aria-label={option?.hint || '检索值'}
          onChange={(event) => onTextChange(event.target.value)}
          onCompositionStart={() => { composing.current = true; }}
          onCompositionEnd={() => { composing.current = false; }}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && !composing.current && !event.nativeEvent.isComposing && event.nativeEvent.keyCode !== 229) {
              event.preventDefault();
              search();
            }
          }}
        />
      )}

      <button type="button" className="primary" onClick={search}>
        检索
      </button>
      <button type="button" className="ghost" onClick={() => {
        setAttemptedSearch(false);
        onClear();
      }} disabled={!hasFilter}>
        清空
      </button>
      {actions ? <div className="search-filter-actions">{actions}</div> : null}
      {showRangeError ? <p className="form-error search-filter-error" id={errorId} role="alert">{rangeError}</p> : null}
    </div>
  );
}
