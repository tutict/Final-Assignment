import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { OFFENSE_PROCESS_STATUSES, LICENSE_PLATE_PATTERN } from './shared';

export const config: EntityConfigs["offenses"] = {
    key: 'offenses',
    label: '违法记录',
    basePath: API_PATHS.OFFENSES,
    idField: 'offenseId',
    displayFields: ['offenseNumber', 'driverName', 'licensePlate', 'offenseType', 'offenseTime', 'offenseLocation', 'fineAmount', 'deductedPoints', 'processStatus', 'offenseId'],
    editableFields: ['offenseCode', 'offenseNumber', 'offenseTime', 'offenseLocation', 'offenseProvince', 'offenseCity', 'driverId', 'vehicleId', 'offenseDescription', 'evidenceType', 'evidenceUrls', 'enforcementAgency', 'fineAmount', 'deductedPoints', 'detentionDays', 'remarks'],
    fields: [
      { name: 'offenseId', type: 'int', readOnly: true },
      // 后端字段：offenseId | 违法记录主键
      // 与 driverId、vehicleId 共同描述哪位驾驶员驾驶哪辆车产生本条违法记录
      { name: 'offenseCode', type: 'String', label: '违法代码', validation: { required: true, message: '请填写违法代码' } },
      // 后端字段：offenseCode | 来源：OffenseInformation.offenseCode
      { name: 'offenseNumber', type: 'String' },
      // 后端字段：offenseNumber | 来源：OffenseInformation.offenseNumber
      {
        name: 'offenseTime',
        type: 'DateTime',
        label: '违法时间',
        validation: { required: true },
      },
      // 后端字段：offenseTime | 违法实际发生时间
      // 区别于 createdAt：createdAt 是记录创建时间
      { name: 'offenseLocation', type: 'String', label: '违法地点', validation: { required: true, message: '请填写违法地点' } },
      // 后端字段：offenseLocation | 来源：OffenseInformation.offenseLocation
      { name: 'offenseProvince', type: 'String' },
      // 后端字段：offenseProvince | 来源：OffenseInformation.offenseProvince
      { name: 'offenseCity', type: 'String' },
      // 后端字段：offenseCity | 来源：OffenseInformation.offenseCity
      { name: 'driverId', type: 'int', label: '驾驶员编号', validation: { required: true, min: 1, message: '请填写有效的驾驶员编号' } },
      // 后端字段：driverId | 关联 DriverInformation.driverId
      // 与 offenseId、vehicleId 共同组成违法记录的驾驶员/车辆关联
      { name: 'vehicleId', type: 'int', label: '车辆编号', validation: { required: true, min: 1, message: '请填写有效的车辆编号' } },
      // 后端字段：vehicleId | 关联 VehicleInformation.vehicleId
      // 与 offenseId、driverId 共同组成违法记录的驾驶员/车辆关联
      { name: 'offenseDescription', type: 'String' },
      // 后端字段：offenseDescription | 来源：OffenseInformation.offenseDescription
      { name: 'evidenceType', type: 'String' },
      // 后端字段：evidenceType | 来源：OffenseInformation.evidenceType
      { name: 'evidenceUrls', type: 'String' },
      // 后端字段：evidenceUrls | 来源：OffenseInformation.evidenceUrls
      { name: 'enforcementAgency', type: 'String' },
      // 后端字段：enforcementAgency | 来源：OffenseInformation.enforcementAgency
      { name: 'enforcementOfficer', type: 'String' },
      // 后端字段：enforcementOfficer | 来源：OffenseInformation.enforcementOfficer
      { name: 'enforcementDevice', type: 'String' },
      // 后端字段：enforcementDevice | 来源：OffenseInformation.enforcementDevice
      {
        name: 'processStatus',
        type: 'String',
        label: '处理状态',
        validation: {
          required: true,
          enum: OFFENSE_PROCESS_STATUSES,
          message: '请选择有效的处理状态',
        },
      },
      // 后端字段：processStatus | 枚举来源：后端 OffenseProcessState；前端展示见 STATUS/STATUSES 常量
      // 枚举：Unprocessed / Processing / Processed / Appealing / Appeal_Approved / Appeal_Rejected / Cancelled
      // 由后端 workflow/state machine 控制；不在 editableFields 中，前端表单不应直接修改
      { name: 'notificationStatus', type: 'String' },
      // 后端字段：notificationStatus | 枚举：Not_Sent / Sent / Received / Confirmed
      // 表示违法通知送达进度；@todo 确认通知失败是否使用额外枚举值
      { name: 'notificationTime', type: 'DateTime' },
      // 后端字段：notificationTime | 来源：OffenseInformation.notificationTime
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
      // 后端字段：fineAmount | 来源：OffenseInformation.fineAmount
      { name: 'deductedPoints', type: 'int' },
      // 后端字段：deductedPoints | 来源：OffenseInformation.deductedPoints
      { name: 'detentionDays', type: 'int' },
      // 后端字段：detentionDays | 来源：OffenseInformation.detentionDays
      { name: 'processTime', type: 'DateTime' },
      // 后端字段：processTime | 来源：OffenseInformation.processTime
      { name: 'processHandler', type: 'String' },
      // 后端字段：processHandler | 来源：OffenseInformation.processHandler
      { name: 'processResult', type: 'String' },
      // 后端字段：processResult | 来源：OffenseInformation.processResult
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | @readonly 记录创建时间，由后端生成
      // 区别于 offenseTime：本字段表示记录进入系统的时间
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：OffenseInformation.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：OffenseInformation.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：OffenseInformation.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：OffenseInformation.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：OffenseInformation.remarks
      {
        name: 'licensePlate',
        type: 'String',
        label: '车牌号',
        validation: {
          pattern: LICENSE_PLATE_PATTERN,
          message: '请输入有效的车牌号',
        },
      },
      // 后端字段：licensePlate | @deprecated 兼容聚合展示字段，不属于 OffenseRecord 核心表字段
      // @todo 确认是否来自车辆关联查询或视图 DTO
      { name: 'driverName', type: 'String' },
      // 后端字段：driverName | @deprecated 兼容聚合展示字段，不属于 OffenseRecord 核心表字段
      // @todo 确认是否来自驾驶员关联查询或视图 DTO
      { name: 'offenseType', type: 'String' },
      // 后端字段：offenseType | @deprecated 兼容聚合展示字段，不属于 OffenseRecord 核心表字段
      // @todo 确认是否来自违法类型字典关联查询或视图 DTO
      // @todo 后端模型包含 idempotencyKey；当前实体配置未声明该字段。
      // 仅添加注释不新增字段，需确认是否应作为只读兼容字段暴露。
    ],
  };
