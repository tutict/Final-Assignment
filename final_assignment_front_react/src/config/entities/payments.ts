import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["payments"] = {
    key: 'payments',
    label: '缴费记录',
    basePath: API_PATHS.PAYMENTS,
    idField: 'paymentId',
    // 缴费记录由罚款办理流程产生，前端仅作只读流水查询（对齐 Flutter：无独立缴费 CRUD 页，
    // PaymentRecordControllerApi 仅在违法/罚款工作流中调用）。清空 editableFields 以进入只读表格视图。
    editableFields: [],
    displayFields: ['payerName', 'paymentNumber', 'paymentAmount', 'paymentMethod', 'paymentTime', 'paymentStatus', 'receiptNumber', 'paymentId'],
    fields: [
      { name: 'paymentId', type: 'int', readOnly: true },
      // 后端字段：paymentId | 来源：PaymentRecord.paymentId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'fineId', type: 'int' },
      // 后端字段：fineId | 关联 FineInformation.fineId
      // 关系：FineInformation 1:N PaymentRecord；多笔缴费/退款流水可指向同一罚款记录
      { name: 'paymentNumber', type: 'String' },
      // 后端字段：paymentNumber | 来源：PaymentRecord.paymentNumber
      { name: 'paymentAmount', type: 'double' },
      // 后端字段：paymentAmount | 来源：PaymentRecord.paymentAmount
      { name: 'paymentMethod', type: 'select', options: ['Cash', 'BankCard', 'Alipay', 'WeChat', 'BankTransfer', 'Other'], validation: { required: true } },
      // 后端字段：paymentMethod | 来源：PaymentRecord.paymentMethod
      { name: 'paymentTime', type: 'DateTime' },
      // 后端字段：paymentTime | 来源：PaymentRecord.paymentTime
      { name: 'paymentChannel', type: 'String' },
      // 后端字段：paymentChannel | 来源：PaymentRecord.paymentChannel
      { name: 'payerName', type: 'String' },
      // 后端字段：payerName | 来源：PaymentRecord.payerName
      { name: 'payerIdCard', type: 'String' },
      // 后端字段：payerIdCard | 缴款人身份证号
      // @sensitive 涉及个人身份信息，前端展示需脱敏
      { name: 'payerContact', type: 'String' },
      // 后端字段：payerContact | 缴款人联系电话
      // @sensitive 涉及个人联系方式，前端展示需脱敏
      { name: 'bankName', type: 'String' },
      // 后端字段：bankName | 来源：PaymentRecord.bankName
      { name: 'bankAccount', type: 'String' },
      // 后端字段：bankAccount | 银行账号
      // @sensitive 不应在前端展示完整原始值
      { name: 'transactionId', type: 'String' },
      // 后端字段：transactionId | 来源：PaymentRecord.transactionId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'receiptNumber', type: 'String' },
      // 后端字段：receiptNumber | 来源：PaymentRecord.receiptNumber
      { name: 'receiptUrl', type: 'String' },
      // 后端字段：receiptUrl | 来源：PaymentRecord.receiptUrl
      { name: 'paymentStatus', type: 'String' },
      // 后端字段：paymentStatus | 枚举：Pending / Success / Failed / Refunded / Cancelled
      // 支付流水状态，区别于 FineInformation.paymentStatus 的罚款整体缴纳进度
      { name: 'refundAmount', type: 'double' },
      // 后端字段：refundAmount | 来源：PaymentRecord.refundAmount
      { name: 'refundTime', type: 'DateTime' },
      // 后端字段：refundTime | 来源：PaymentRecord.refundTime
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：PaymentRecord.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：PaymentRecord.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：PaymentRecord.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：PaymentRecord.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：PaymentRecord.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：PaymentRecord.remarks
    ],
  };
