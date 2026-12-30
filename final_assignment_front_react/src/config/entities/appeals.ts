import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { PHONE_PATTERN, ID_CARD_PATTERN } from './shared';

export const config: EntityConfigs["appeals"] = {
    key: 'appeals',
    label: '申诉记录',
    basePath: API_PATHS.APPEAL_LIST,
    idField: 'appealId',
    displayFields: ['appellantName', 'appealNumber', 'appealType', 'appealTime', 'acceptanceStatus', 'processStatus', 'processResult', 'appealId'],
    editableFields: ['offenseId', 'appealNumber', 'appellantName', 'appellantIdCard', 'appellantContact', 'appellantEmail', 'appellantAddress', 'appealType', 'appealReason', 'appealTime', 'evidenceDescription', 'evidenceUrls'],
    fields: [
      { name: 'appealId', type: 'int', readOnly: true },
      // 后端字段：appealId | 来源：AppealRecord.appealId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'offenseId', type: 'int', label: '违法编号', validation: { required: true, min: 1, message: '请填写要申诉的违法编号' } },
      // 后端字段：offenseId | 来源：AppealRecord.offenseId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'appealNumber', type: 'String' },
      // 后端字段：appealNumber | 来源：AppealRecord.appealNumber
      { name: 'appellantName', type: 'String', label: '申诉人', validation: { required: true, message: '请填写申诉人姓名' } },
      // 后端字段：appellantName | 来源：AppealRecord.appellantName
      {
        name: 'appellantIdCard',
        type: 'String',
        label: '身份证号',
        validation: {
          required: true,
          pattern: ID_CARD_PATTERN,
          message: '请输入有效的 18 位身份证号',
        },
      },
      // 后端字段：appellantIdCard | 来源：AppealRecord.appellantIdCard
      {
        name: 'appellantContact',
        type: 'String',
        label: '联系电话',
        validation: {
          required: true,
          pattern: PHONE_PATTERN,
          message: '请输入有效的 11 位手机号',
        },
      },
      // 后端字段：appellantContact | 来源：AppealRecord.appellantContact
      { name: 'appellantEmail', type: 'String' },
      // 后端字段：appellantEmail | 来源：AppealRecord.appellantEmail
      { name: 'appellantAddress', type: 'String' },
      // 后端字段：appellantAddress | 来源：AppealRecord.appellantAddress
      { name: 'appealType', type: 'String' },
      // 后端字段：appealType | 来源：AppealRecord.appealType
      { name: 'appealReason', type: 'String', label: '申诉理由', validation: { required: true, message: '请填写申诉理由' } },
      // 后端字段：appealReason | 来源：AppealRecord.appealReason
      { name: 'appealTime', type: 'DateTime', label: '申诉时间', validation: { required: true, message: '请填写申诉时间' } },
      // 后端字段：appealTime | 来源：AppealRecord.appealTime
      { name: 'evidenceDescription', type: 'String' },
      // 后端字段：evidenceDescription | 来源：AppealRecord.evidenceDescription
      { name: 'evidenceUrls', type: 'String' },
      // 后端字段：evidenceUrls | 来源：AppealRecord.evidenceUrls
      { name: 'acceptanceStatus', type: 'String' },
      // 后端字段：acceptanceStatus | 枚举：Pending / Accepted / Rejected / Need_Supplement
      // 申诉受理状态，来源于后端 AppealAcceptanceState
      { name: 'acceptanceTime', type: 'DateTime' },
      // 后端字段：acceptanceTime | 来源：AppealRecord.acceptanceTime
      { name: 'acceptanceHandler', type: 'String' },
      // 后端字段：acceptanceHandler | 来源：AppealRecord.acceptanceHandler
      { name: 'rejectionReason', type: 'String' },
      // 后端字段：rejectionReason | 来源：AppealRecord.rejectionReason
      { name: 'processStatus', type: 'String' },
      // 后端字段：processStatus | 枚举：Unprocessed / Under_Review / Approved / Rejected / Withdrawn（Approved/Rejected 见 STATUSES 常量）
      // 由后端 workflow 控制，前端审核按钮应通过 workflowPermissions 判断
      { name: 'processTime', type: 'DateTime' },
      // 后端字段：processTime | 来源：AppealRecord.processTime
      { name: 'processResult', type: 'String' },
      // 后端字段：processResult | 来源：AppealRecord.processResult
      { name: 'processHandler', type: 'String' },
      // 后端字段：processHandler | 来源：AppealRecord.processHandler
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：AppealRecord.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：AppealRecord.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
    ],
  };
