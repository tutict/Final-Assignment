import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["progress"] = {
    key: 'progress',
    label: '业务进度',
    basePath: API_PATHS.PROGRESS,
    idField: 'id',
    useCustomPage: true,
    displayFields: ['businessType', 'businessStatus', 'createdTime', 'modifiedTime', 'id'],
    editableFields: [],
    fields: [
      { name: 'id', type: 'int', readOnly: true },
      // 后端字段：id | 来源：SysRequestHistory.id
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'idempotencyKey', type: 'String' },
      // 后端字段：idempotencyKey | 幂等键，由后端生成，用于防重复提交
      // 前端不应手动设置此字段
      { name: 'requestMethod', type: 'String' },
      // 后端字段：requestMethod | 来源：SysRequestHistory.requestMethod
      { name: 'requestUrl', type: 'String' },
      // 后端字段：requestUrl | 来源：SysRequestHistory.requestUrl
      { name: 'requestParams', type: 'String' },
      // 后端字段：requestParams | 请求参数快照
      // @sensitive 可能包含业务入参或个人信息，展示和日志输出前应脱敏
      { name: 'businessType', type: 'String' },
      // 后端字段：businessType | 来源：SysRequestHistory.businessType
      { name: 'businessId', type: 'int' },
      // 后端字段：businessId | 来源：SysRequestHistory.businessId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'businessStatus', type: 'String' },
      // 后端字段：businessStatus | 业务层状态：PROCESSING / SUCCESS / FAILED
      // 区别于 HTTP 状态码；表示幂等请求对应业务的处理结果
      { name: 'userId', type: 'int' },
      // 后端字段：userId | 来源：SysRequestHistory.userId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'requestIp', type: 'String' },
      // 后端字段：requestIp | 来源：SysRequestHistory.requestIp
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysRequestHistory.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysRequestHistory.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysRequestHistory.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
    ],
  };
