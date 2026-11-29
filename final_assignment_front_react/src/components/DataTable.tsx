import type { ReactNode } from 'react';

const IDENTITY_FIELDS = ['logId', 'paymentId', 'appealId', 'deductionId', 'reviewId', 'fineId', 'offenseId', 'driverId', 'vehicleId', 'userId', 'id', 'key'];

function identityForRow(row: Record<string, unknown>, index: number, idField?: string): string {
  const candidates = idField ? [idField, ...IDENTITY_FIELDS] : IDENTITY_FIELDS;
  for (const field of candidates) {
    const value = row[field];
    if (value !== undefined && value !== null && value !== '') {
      return field + ':' + String(value);
    }
  }
  return 'row:' + String(index);
}

/**
 * 主键在部分聚合视图里并不唯一（例如操作日志的 userId 会被多行复用），
 * 直接用作 React key 会触发重复键警告并导致行错位，因此为重复项追加序号后缀。
 */
function buildRowKeys(rows: Array<Record<string, unknown>>, idField?: string): string[] {
  const seen = new Map<string, number>();
  return rows.map((row, index) => {
    const base = identityForRow(row, index, idField);
    const count = seen.get(base) ?? 0;
    seen.set(base, count + 1);
    return count === 0 ? base : `${base}#${count}`;
  });
}


export interface DataTableColumn {
  key: string;
  label: string;
  render?: (row: Record<string, unknown>) => ReactNode;
}

interface DataTableProps {
  columns: DataTableColumn[];
  rows: Array<Record<string, unknown>>;
  idField?: string;
  onEdit?: (row: Record<string, unknown>) => void;
  onDelete?: (row: Record<string, unknown>) => void;
  onView?: (row: Record<string, unknown>) => void;
  onRowClick?: (row: Record<string, unknown>) => void;
  emptyMessage?: string;
  getRowErrorMessage?: (row: Record<string, unknown>) => string | null | undefined;
  actionsDisabled?: boolean;
}

export default function DataTable({
  columns,
  rows,
  idField,
  onEdit,
  onDelete,
  onView,
  onRowClick,
  emptyMessage = '暂无记录。可以调整筛选，或使用页面上的主操作新增。',
  getRowErrorMessage,
  actionsDisabled = false,
}: DataTableProps) {
  const viewAction = onView ?? onRowClick;
  const actionCount = [onEdit, onDelete, viewAction].filter(Boolean).length;
  const hasActions = actionCount > 0;
  const useMenu = actionCount > 2;
  const colSpan = columns.length + (hasActions ? 1 : 0);
  const rowKeys = buildRowKeys(rows, idField);

  return (
    <div className="table-card" role="region" aria-label="数据表格" tabIndex={0}>
      <table>
        <thead>
          <tr>
            {columns.map((col) => (
              <th key={col.key} scope="col">{col.label}</th>
            ))}
            {hasActions ? <th scope="col">操作</th> : null}
          </tr>
        </thead>
        <tbody>
          {rows.length === 0 ? (
            <tr>
              <td colSpan={colSpan} className="table-empty">
                {emptyMessage}
              </td>
            </tr>
          ) : (
            rows.map((row, index) => {
              const rowErrorMessage = getRowErrorMessage?.(row);
              const rowKey = rowKeys[index];

              if (rowErrorMessage) {
                return (
                  <tr key={rowKey}>
                    <td colSpan={colSpan} className="table-empty form-error">
                      {rowErrorMessage}
                    </td>
                  </tr>
                );
              }

              return (
                <tr key={rowKey} onClick={onRowClick ? () => onRowClick(row) : undefined} style={onRowClick ? { cursor: 'pointer' } : undefined}>
                  {columns.map((col) => (
                    <td key={col.key}>
                      <div className="table-cell-content">
                        {col.render ? col.render(row) : (row[col.key] as React.ReactNode)}
                      </div>
                    </td>
                  ))}
                  {hasActions ? (
                    <td onClick={(event) => event.stopPropagation()}>
                      <div className="table-actions">
                      {useMenu ? (
                        <details className="row-menu">
                          <summary>操作</summary>
                          {viewAction ? <button type="button" className="link-button" onClick={() => viewAction(row)}>详情</button> : null}
                          {onEdit ? <button type="button" className="link-button" onClick={() => onEdit(row)} disabled={actionsDisabled}>编辑</button> : null}
                          {onDelete ? <button type="button" className="link-button danger" onClick={() => onDelete(row)} disabled={actionsDisabled}>删除</button> : null}
                        </details>
                      ) : (
                        <>
                          {viewAction ? <button type="button" className="link-button" onClick={() => viewAction(row)}>详情</button> : null}
                          {onEdit ? <button type="button" className="link-button" onClick={() => onEdit(row)} disabled={actionsDisabled}>编辑</button> : null}
                          {onDelete ? <button type="button" className="link-button danger" onClick={() => onDelete(row)} disabled={actionsDisabled}>删除</button> : null}
                        </>
                      )}
                      </div>
                    </td>
                  ) : null}
                </tr>
              );
            })
          )}
        </tbody>
      </table>
    </div>
  );
}
