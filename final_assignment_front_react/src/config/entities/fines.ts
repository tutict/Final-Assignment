import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { FINE_PAYMENT_STATUSES } from './shared';

export const config: EntityConfigs["fines"] = {
    key: 'fines',
    label: '罚款记录',
    basePath: API_PATHS.FINES,
    idField: 'fineId',
    displayFields: ['fineNumber', 'fineAmount', 'lateFee', 'totalAmount', 'paymentDeadline', 'paymentStatus', 'fineId'],
    editableFields: ['offenseId', 'fineNumber', 'fineAmount', 'lateFee', 'totalAmount', 'fineDate', 'paymentDeadline', 'issuingAuthority', 'paymentStatus', 'remarks'],
    fields: [
      { name: 'fineId', type: 'int', readOnly: true },
      // 后端字段：fineId | 来源：FineInformation.fineId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'offenseId', type: 'int', label: '违法编号', validation: { required: true, min: 1, message: '请填写关联的违法编号' } },
      // 后端字段：offenseId | 关联 OffenseInformation.offenseId
      // 一条违法记录可生成对应罚款记录，具体唯一性由后端约束确认
      { name: 'fineNumber', type: 'String' },
      // 后端字段：fineNumber | 来源：FineInformation.fineNumber
      {
        name: 'fineAmount',
        type: 'double',
        label: '罚款金额',
        validation: {
          required: true,
          min: 0,
          max: 100000,
          message: '罚款金额须在 0 ~ 100,000 之间',
        },
      },
      // 后端字段：fineAmount | 基础罚款金额
      // 通常与 lateFee 共同计算 totalAmount，最终金额以后端返回为准
      { name: 'lateFee', type: 'double' },
      // 后端字段：lateFee | 滞纳金金额
      // 是否产生滞纳金由后端根据 paymentDeadline 和支付状态计算
      { name: 'totalAmount', type: 'double' },
      // 后端字段：totalAmount | 应缴总金额
      // 通常由 fineAmount + lateFee 形成；如有减免，以后端计算结果为准
      { name: 'fineDate', type: 'Date' },
      // 后端字段：fineDate | 来源：FineInformation.fineDate
      { name: 'paymentDeadline', type: 'Date' },
      // 后端字段：paymentDeadline | 来源：FineInformation.paymentDeadline
      { name: 'issuingAuthority', type: 'String' },
      // 后端字段：issuingAuthority | 来源：FineInformation.issuingAuthority
      { name: 'handler', type: 'String' },
      // 后端字段：handler | 来源：FineInformation.handler
      { name: 'approver', type: 'String' },
      // 后端字段：approver | 来源：FineInformation.approver
      {
        name: 'paymentStatus',
        type: 'String',
        label: '支付状态',
        validation: {
          required: true,
          enum: FINE_PAYMENT_STATUSES,
          message: '请选择有效的支付状态',
        },
      },
      // 后端字段：paymentStatus | 枚举：Unpaid / Partial / Paid / Overdue / Waived
      // 支付状态，描述缴款进度；区别于 status 的罚单记录状态
      { name: 'paidAmount', type: 'double' },
      // 后端字段：paidAmount | 已支付金额
      // 通常与 totalAmount 一起计算 unpaidAmount，最终金额以后端返回为准
      { name: 'unpaidAmount', type: 'double' },
      // 后端字段：unpaidAmount | 未支付金额
      // 通常为 totalAmount 扣除 paidAmount 后的结果，最终金额以后端返回为准
      { name: 'fineTime', type: 'String' },
      // 后端字段：fineTime | @deprecated 旧版前端兼容字段，后端 FineRecord 未显式声明
      // @todo 确认是否应改用 fineDate
      { name: 'payee', type: 'String' },
      // 后端字段：payee | @deprecated 旧版前端兼容字段，后端 FineRecord 未显式声明
      // @todo 确认是否来自支付收款配置或 PaymentRecord
      { name: 'accountNumber', type: 'String' },
      // 后端字段：accountNumber | @deprecated 旧版前端兼容字段，后端 FineRecord 未显式声明
      // @todo 确认是否来自支付收款配置，展示时需避免暴露完整账号
      { name: 'bank', type: 'String' },
      // 后端字段：bank | @deprecated 旧版前端兼容字段，后端 FineRecord 未显式声明
      // @todo 确认是否来自支付收款配置
      { name: 'receiptNumber', type: 'String' },
      // 后端字段：receiptNumber | @deprecated 旧版前端兼容字段，后端 FineRecord 未显式声明
      // @todo 确认是否应来自 PaymentRecord.receiptNumber
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：FineInformation.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：FineInformation.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：FineInformation.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：FineInformation.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：FineInformation.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：FineInformation.remarks
      { name: 'status', type: 'String' },
      // 后端字段：status | 罚单记录状态，区别于 paymentStatus 的支付状态
      // @todo 后端 FineRecord 当前未显式声明 status 字段，需确认枚举值和来源
      // @todo 后端模型包含 idempotencyKey；当前实体配置未声明该字段。
      // 仅添加注释不新增字段，需确认是否应作为只读兼容字段暴露。
    ],
  };
