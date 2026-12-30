import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["systemLogs"] = {
    key: 'systemLogs',
    label: '系统日志',
    basePath: API_PATHS.SYSTEM_LOGS,
    idField: 'id',
    useCustomPage: true,
    displayFields: ['logContent', 'logType', 'operationUser', 'operationTime', 'operationIpAddress', 'remarks', 'logId'],
    editableFields: [],
    fields: [
      { name: 'logId', type: 'int', readOnly: true },
      // 后端字段：logId | 来源：SystemLogView.logId
      // 标识/关联字段，写入时需以后端约束为准
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'logType', type: 'String', readOnly: true },
      // 后端字段：logType | 来源：SystemLogView.logType
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'logContent', type: 'String', readOnly: true },
      // 后端字段：logContent | 来源：SystemLogView.logContent
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationTime', type: 'DateTime', readOnly: true },
      // 后端字段：operationTime | 来源：SystemLogView.operationTime
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationUser', type: 'String', readOnly: true },
      // 后端字段：operationUser | 来源：SystemLogView.operationUser
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationIpAddress', type: 'String', readOnly: true },
      // 后端字段：operationIpAddress | 来源：SystemLogView.operationIpAddress
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'remarks', type: 'String', readOnly: true },
      // 后端字段：remarks | 来源：SystemLogView.remarks
      // @readonly 日志实体不可编辑，前端仅用于审计展示
    ],
  };
