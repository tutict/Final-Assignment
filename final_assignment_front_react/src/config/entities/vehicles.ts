import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { ID_CARD_PATTERN } from './shared';

export const config: EntityConfigs["vehicles"] = {
    key: 'vehicles',
    label: '车辆信息',
    basePath: API_PATHS.VEHICLES,
    idField: 'vehicleId',
    displayFields: ['licensePlate', 'vehicleType', 'brand', 'model', 'ownerName', 'ownerContact', 'status', 'vehicleId'],
    editableFields: ['licensePlate', 'plateColor', 'vehicleType', 'brand', 'model', 'vehicleColor', 'engineNumber', 'frameNumber', 'ownerName', 'ownerIdCard', 'ownerContact', 'ownerAddress', 'firstRegistrationDate', 'registrationDate', 'issuingAuthority', 'status', 'inspectionExpiryDate', 'insuranceExpiryDate', 'remarks'],
    fields: [
      { name: 'vehicleId', type: 'int', readOnly: true },
      // 后端字段：vehicleId | 来源：VehicleInformation.vehicleId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'licensePlate', type: 'String', label: '车牌号', validation: { required: true, message: '请填写车牌号' } },
      // 后端字段：licensePlate | 来源：VehicleInformation.licensePlate
      { name: 'plateColor', type: 'String' },
      // 后端字段：plateColor | 来源：VehicleInformation.plateColor
      {
        name: 'vehicleType',
        type: 'String',
        label: '车辆类型',
        validation: { enum: ['SmallCar', 'LargeCar', 'Motorcycle', 'Trailer'], message: '请选择车辆类型' },
      },
      // 后端字段：vehicleType | 来源：VehicleInformation.vehicleType
      { name: 'brand', type: 'String' },
      // 后端字段：brand | 来源：VehicleInformation.brand
      { name: 'model', type: 'String' },
      // 后端字段：model | 来源：VehicleInformation.model
      { name: 'vehicleColor', type: 'String' },
      // 后端字段：vehicleColor | 来源：VehicleInformation.vehicleColor
      { name: 'engineNumber', type: 'String' },
      // 后端字段：engineNumber | 来源：VehicleInformation.engineNumber
      { name: 'frameNumber', type: 'String' },
      // 后端字段：frameNumber | 来源：VehicleInformation.frameNumber
      { name: 'ownerName', type: 'String', label: '车主姓名', validation: { required: true, message: '请填写车主姓名' } },
      // 后端字段：ownerName | 来源：VehicleInformation.ownerName
      {
        name: 'ownerIdCard',
        type: 'String',
        label: '车主身份证号',
        validation: { required: true, pattern: ID_CARD_PATTERN, message: '请输入有效的 18 位身份证号' },
      },
      // 后端字段：ownerIdCard | 来源：VehicleInformation.ownerIdCard
      { name: 'ownerContact', type: 'String' },
      // 后端字段：ownerContact | 来源：VehicleInformation.ownerContact
      { name: 'ownerAddress', type: 'String' },
      // 后端字段：ownerAddress | 来源：VehicleInformation.ownerAddress
      { name: 'firstRegistrationDate', type: 'Date' },
      // 后端字段：firstRegistrationDate | 来源：VehicleInformation.firstRegistrationDate
      { name: 'registrationDate', type: 'Date' },
      // 后端字段：registrationDate | 来源：VehicleInformation.registrationDate
      { name: 'issuingAuthority', type: 'String' },
      // 后端字段：issuingAuthority | 来源：VehicleInformation.issuingAuthority
      {
        name: 'status',
        type: 'String',
        label: '状态',
        validation: { enum: ['Active', 'Inactive', 'Scrapped', 'Stolen', 'Mortgaged'], message: '请选择车辆状态' },
      },
      // 后端字段：status | 枚举：Active / Inactive / Scrapped / Stolen / Mortgaged
      // 车辆当前状态，区别于 plateStatusSnapshot 的历史快照语义
      { name: 'inspectionExpiryDate', type: 'Date' },
      // 后端字段：inspectionExpiryDate | 来源：VehicleInformation.inspectionExpiryDate
      { name: 'insuranceExpiryDate', type: 'Date' },
      // 后端字段：insuranceExpiryDate | 来源：VehicleInformation.insuranceExpiryDate
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：VehicleInformation.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：VehicleInformation.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：VehicleInformation.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：VehicleInformation.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：VehicleInformation.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：VehicleInformation.remarks
      { name: 'plateStatusSnapshot', type: 'String' },
      // 后端字段：currentStatus | @deprecated 兼容旧版 UI 字段，保留为车牌状态快照
      // 记录违法发生时的车牌状态，不代表车辆当前 status；需后端确认快照来源
    ],
  };
