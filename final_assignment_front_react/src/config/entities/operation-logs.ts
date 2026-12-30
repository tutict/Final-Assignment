import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["operationLogs"] = {
    key: 'operationLogs',
    label: '操作日志',
    basePath: API_PATHS.OPERATION_LOGS,
    idField: 'logId',
    displayFields: ['username', 'operationContent', 'operationType', 'operationModule', 'operationTime', 'operationResult', 'requestMethod', 'requestUrl', 'logId'],
    editableFields: [],
    fields: [
      { name: 'logId', type: 'int', readOnly: true },
      // 后端字段：logId | 来源：AuditOperationLog.logId
      // 标识/关联字段，写入时需以后端约束为准
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationType', type: 'String' },
      // 后端字段：operationType | 来源：AuditOperationLog.operationType
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationModule', type: 'String' },
      // 后端字段：operationModule | 来源：AuditOperationLog.operationModule
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationFunction', type: 'String' },
      // 后端字段：operationFunction | 来源：AuditOperationLog.operationFunction
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationContent', type: 'String' },
      // 后端字段：operationContent | 来源：AuditOperationLog.operationContent
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationTime', type: 'DateTime' },
      // 后端字段：operationTime | 来源：AuditOperationLog.operationTime
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'userId', type: 'int' },
      // 后端字段：userId | 来源：AuditOperationLog.userId
      // 标识/关联字段，写入时需以后端约束为准
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'username', type: 'String' },
      // 后端字段：username | 来源：AuditOperationLog.username
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'realName', type: 'String' },
      // 后端字段：realName | 来源：AuditOperationLog.realName
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'requestMethod', type: 'String' },
      // 后端字段：requestMethod | 来源：AuditOperationLog.requestMethod
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'requestUrl', type: 'String' },
      // 后端字段：requestUrl | 来源：AuditOperationLog.requestUrl
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'requestParams', type: 'String' },
      // 后端字段：requestParams | 来源：AuditOperationLog.requestParams
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 请求参数可能包含个人信息或凭据，展示前应脱敏
      { name: 'requestIp', type: 'String' },
      // 后端字段：requestIp | 来源：AuditOperationLog.requestIp
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'operationResult', type: 'String' },
      // 后端字段：operationResult | 来源：AuditOperationLog.operationResult
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'responseData', type: 'String' },
      // 后端字段：responseData | 来源：AuditOperationLog.responseData
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 响应数据可能包含业务敏感信息，展示前应脱敏
      { name: 'errorMessage', type: 'String' },
      // 后端字段：errorMessage | 来源：AuditOperationLog.errorMessage
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'executionTime', type: 'int' },
      // 后端字段：executionTime | 来源：AuditOperationLog.executionTime
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      { name: 'oldValue', type: 'String' },
      // 后端字段：oldValue | 来源：AuditOperationLog.oldValue
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 变更前数据可能包含敏感字段，展示前应脱敏
      { name: 'newValue', type: 'String' },
      // 后端字段：newValue | 来源：AuditOperationLog.newValue
      // @readonly 日志实体不可编辑，前端仅用于审计展示
      // @sensitive 变更后数据可能包含敏感字段，展示前应脱敏
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：AuditOperationLog.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：AuditOperationLog.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：AuditOperationLog.remarks
      // @readonly 日志实体不可编辑，前端仅用于审计展示
    ],
  };
