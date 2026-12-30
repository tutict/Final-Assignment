import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["deductions"] = {
    key: 'deductions',
    label: '扣分记录',
    basePath: API_PATHS.DEDUCTIONS,
    idField: 'deductionId',
    displayFields: ['handler', 'deductedPoints', 'deductionTime', 'scoringCycle', 'status', 'deductionId'],
    editableFields: ['offenseId', 'driverId', 'deductedPoints', 'deductionTime', 'scoringCycle', 'status', 'restoreReason', 'remarks'],
    fields: [
      { name: 'deductionId', type: 'int', readOnly: true },
      // 后端字段：deductionId | 来源：DeductionRecord.deductionId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'offenseId', type: 'int', label: '违法编号', validation: { required: true, min: 1, message: '请填写关联的违法编号' } },
      // 后端字段：offenseId | 来源：DeductionRecord.offenseId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'driverId', type: 'int' },
      // 后端字段：driverId | 来源：DeductionRecord.driverId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'deductedPoints', type: 'int', label: '扣分', validation: { required: true, min: 1, max: 12, message: '扣分须在 1 ~ 12 之间' } },
      // 后端字段：deductedPoints | 来源：DeductionRecord.deductedPoints
      { name: 'deductionTime', type: 'DateTime' },
      // 后端字段：deductionTime | 来源：DeductionRecord.deductionTime
      { name: 'scoringCycle', type: 'String' },
      // 后端字段：scoringCycle | 来源：DeductionRecord.scoringCycle
      { name: 'handler', type: 'String' },
      // 后端字段：handler | 来源：DeductionRecord.handler
      { name: 'handlerDept', type: 'String' },
      // 后端字段：handlerDept | 来源：DeductionRecord.handlerDept
      { name: 'approver', type: 'String' },
      // 后端字段：approver | 来源：DeductionRecord.approver
      { name: 'approvalTime', type: 'DateTime' },
      // 后端字段：approvalTime | 来源：DeductionRecord.approvalTime
      {
        name: 'status',
        type: 'String',
        label: '状态',
        validation: { enum: ['Effective', 'Cancelled', 'Restored'], message: '请选择有效的扣分状态' },
      },
      // 后端字段：status | 枚举：Effective / Cancelled / Restored
      // 扣分记录状态，Cancelled/Restored 可能触发积分恢复逻辑
      { name: 'restoreTime', type: 'DateTime' },
      // 后端字段：restoreTime | 来源：DeductionRecord.restoreTime
      { name: 'restoreReason', type: 'String' },
      // 后端字段：restoreReason | 来源：DeductionRecord.restoreReason
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：DeductionRecord.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：DeductionRecord.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：DeductionRecord.remarks
    ],
  };
