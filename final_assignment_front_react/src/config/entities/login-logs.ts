import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["loginLogs"] = {
    key: 'loginLogs',
    label: '登录日志',
    basePath: API_PATHS.LOGIN_LOGS,
    idField: 'logId',
    displayFields: ['username', 'loginTime', 'logoutTime', 'loginResult', 'failureReason', 'loginIp', 'loginLocation', 'browserType', 'osType', 'deviceType', 'logId'],
    editableFields: [],
    fields: [
      { name: 'logId', type: 'int', readOnly: true },
      // 后端字段：logId | 来源：AuditLoginLog.logId
      // 标识/关联字段，写入时需以后端约束为准
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'username', type: 'String' },
      // 后端字段：username | 来源：AuditLoginLog.username
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'loginTime', type: 'DateTime' },
      // 后端字段：loginTime | 来源：AuditLoginLog.loginTime
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'logoutTime', type: 'DateTime' },
      // 后端字段：logoutTime | 来源：AuditLoginLog.logoutTime
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'loginResult', type: 'String' },
      // 后端字段：loginResult | 来源：AuditLoginLog.loginResult
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'failureReason', type: 'String' },
      // 后端字段：failureReason | 来源：AuditLoginLog.failureReason
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'loginIp', type: 'String' },
      // 后端字段：loginIp | 来源：AuditLoginLog.loginIp
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'loginLocation', type: 'String' },
      // 后端字段：loginLocation | 来源：AuditLoginLog.loginLocation
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'browserType', type: 'String' },
      // 后端字段：browserType | 来源：AuditLoginLog.browserType
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'browserVersion', type: 'String' },
      // 后端字段：browserVersion | 来源：AuditLoginLog.browserVersion
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'osType', type: 'String' },
      // 后端字段：osType | 来源：AuditLoginLog.osType
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'osVersion', type: 'String' },
      // 后端字段：osVersion | 来源：AuditLoginLog.osVersion
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'deviceType', type: 'String' },
      // 后端字段：deviceType | 来源：AuditLoginLog.deviceType
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'userAgent', type: 'String' },
      // 后端字段：userAgent | 来源：AuditLoginLog.userAgent
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'sessionId', type: 'String' },
      // 后端字段：sessionId | 来源：AuditLoginLog.sessionId
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 会话标识，不应在前端展示完整原始值
      { name: 'token', type: 'String' },
      // 后端字段：token | 来源：AuditLoginLog.token
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 访问令牌，不应在前端展示原始值
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：AuditLoginLog.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：AuditLoginLog.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：AuditLoginLog.remarks
      // @readonly 日志实体不可编辑，前端仅用于审计展示
    ],
  };
