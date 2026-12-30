import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["drivers"] = {
    key: 'drivers',
    label: '驾驶员信息',
    basePath: API_PATHS.DRIVERS,
    idField: 'driverId',
    displayFields: ['name', 'idCardNumber', 'contactNumber', 'driverLicenseNumber', 'licenseType', 'currentPoints', 'status', 'driverId'],
    editableFields: ['name', 'idCardNumber', 'gender', 'birthdate', 'contactNumber', 'email', 'address', 'driverLicenseNumber', 'licenseType', 'firstLicenseDate', 'issueDate', 'expiryDate', 'issuingAuthority', 'status', 'remarks'],
    fields: [
      { name: 'driverId', type: 'int', readOnly: true },
      // 后端字段：driverId | 来源：DriverInformation.driverId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'name', type: 'String', label: '姓名', validation: { required: true, message: '请填写姓名' } },
      // 后端字段：name | 来源：DriverInformation.name
      { name: 'idCardNumber', type: 'String' },
      // 后端字段：idCardNumber | 来源：DriverInformation.idCardNumber
      { name: 'gender', type: 'select', label: '性别', options: ['Male', 'Female', 'Other'], validation: { enum: ['Male', 'Female', 'Other'] } },
      // 后端字段：gender | 来源：DriverInformation.gender
      { name: 'birthdate', type: 'Date', label: '出生日期', validation: { required: true, message: '请填写出生日期' } },
      // 后端字段：birthdate | 来源：DriverInformation.birthdate
      { name: 'contactNumber', type: 'String' },
      // 后端字段：contactNumber | 来源：DriverInformation.contactNumber
      { name: 'email', type: 'String' },
      // 后端字段：email | 来源：DriverInformation.email
      { name: 'address', type: 'String' },
      // 后端字段：address | 来源：DriverInformation.address
      { name: 'driverLicenseNumber', type: 'String', label: '驾驶证号', validation: { required: true, message: '请填写驾驶证号' } },
      // 后端字段：driverLicenseNumber | 来源：DriverInformation.driverLicenseNumber
      { name: 'licenseType', type: 'String' },
      // 后端字段：licenseType | 来源：DriverInformation.licenseType
      { name: 'allowedVehicleType', type: 'String' },
      // 后端字段：allowedVehicleType | @todo 确认后端字段名和 DTO 来源，暂时按字面推断
      // 可能是准驾车型兼容字段，需确认是否对应 licenseType 或独立字段
      { name: 'firstLicenseDate', type: 'Date', label: '初次领证日期', validation: { required: true, message: '请填写初次领证日期' } },
      // 后端字段：firstLicenseDate | 来源：DriverInformation.firstLicenseDate
      { name: 'issueDate', type: 'Date', label: '发证日期', validation: { required: true, message: '请填写发证日期' } },
      // 后端字段：issueDate | 来源：DriverInformation.issueDate
      { name: 'expiryDate', type: 'Date', label: '有效期止', validation: { required: true, message: '请填写有效期止' } },
      // 后端字段：expiryDate | 来源：DriverInformation.expiryDate
      { name: 'issuingAuthority', type: 'String' },
      // 后端字段：issuingAuthority | 来源：DriverInformation.issuingAuthority
      { name: 'currentPoints', type: 'int' },
      // 后端字段：currentPoints | 来源：DriverInformation.currentPoints
      { name: 'totalDeductedPoints', type: 'int' },
      // 后端字段：totalDeductedPoints | 来源：DriverInformation.totalDeductedPoints
      { name: 'status', type: 'select', label: '驾驶证状态', options: ['Active', 'Suspended', 'Revoked', 'Expired'], validation: { enum: ['Active', 'Suspended', 'Revoked', 'Expired'] } },
      // 后端字段：status | 枚举：Active / Suspended / Revoked / Expired
      // 驾驶证状态，区别于用户账号状态或车辆状态
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：DriverInformation.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：DriverInformation.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：DriverInformation.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：DriverInformation.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：DriverInformation.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：DriverInformation.remarks
    ],
  };
