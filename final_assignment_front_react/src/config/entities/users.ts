import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { ROLES } from '../../constants/roles';
import { EMAIL_PATTERN } from './shared';

export const config: EntityConfigs["users"] = {
    key: 'users',
    label: '用户管理',
    basePath: API_PATHS.USERS,
    idField: 'userId',
    displayFields: ['realName', 'username', 'contactNumber', 'email', 'department', 'position', 'status', 'lastLoginTime', 'userId'],
    editableFields: ['username', 'realName', 'gender', 'contactNumber', 'email', 'department', 'position', 'employeeNumber', 'status', 'accountExpiryDate', 'remarks'],
    fields: [
      { name: 'userId', type: 'int', readOnly: true },
      // 后端字段：userId | 来源：SysUser.userId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'username', type: 'String' },
      // 后端字段：username | 来源：SysUser.username
      { name: 'password', type: 'String' },
      // 后端字段：password | @sensitive 密码哈希/密文字段
      // 不应在前端展示原始值，也不应通过通用表单回显
      { name: 'salt', type: 'String' },
      // 后端字段：salt | @sensitive 密码盐字段
      // 不应在前端展示或编辑
      { name: 'realName', type: 'String' },
      // 后端字段：realName | 来源：SysUser.realName
      { name: 'idCardNumber', type: 'String' },
      // 后端字段：idCardNumber | 用户身份证号
      // @sensitive 涉及个人身份信息，前端展示需脱敏
      { name: 'gender', type: 'String' },
      // 后端字段：gender | 来源：SysUser.gender
      { name: 'contactNumber', type: 'String' },
      // 后端字段：contactNumber | 联系电话
      // @sensitive 涉及个人联系方式，前端展示需脱敏
      {
        name: 'email',
        type: 'String',
        label: '邮箱',
        validation: {
          pattern: EMAIL_PATTERN,
          message: '请输入有效的邮箱地址',
        },
      },
      // 后端字段：email | 来源：SysUser.email
      { name: 'department', type: 'String' },
      // 后端字段：department | 来源：SysUser.department
      { name: 'position', type: 'String' },
      // 后端字段：position | 来源：SysUser.position
      { name: 'employeeNumber', type: 'String' },
      // 后端字段：employeeNumber | 来源：SysUser.employeeNumber
      { name: 'status', type: 'String' },
      // 后端字段：status | 枚举：Active / Inactive / Locked / Expired
      // 用户账号状态，区别于驾驶证、车辆或角色状态
      {
        name: 'role',
        type: 'String',
        label: '角色',
        validation: {
          required: true,
          enum: Object.values(ROLES),          message: '请选择有效的用户角色',
        },
      },
      // 前端字段：role | 注册/权限上下文使用的角色编码，枚举来源：ROLES 常量
      { name: 'accountExpiryDate', type: 'Date' },
      // 后端字段：accountExpiryDate | 来源：SysUser.accountExpiryDate
      { name: 'loginFailures', type: 'int' },
      // 后端字段：loginFailures | 来源：SysUser.loginFailures
      { name: 'lastLoginTime', type: 'DateTime' },
      // 后端字段：lastLoginTime | 来源：SysUser.lastLoginTime
      { name: 'lastLoginIp', type: 'String' },
      // 后端字段：lastLoginIp | 来源：SysUser.lastLoginIp
      { name: 'passwordUpdateTime', type: 'DateTime' },
      // 后端字段：passwordUpdateTime | 来源：SysUser.passwordUpdateTime
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysUser.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysUser.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：SysUser.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：SysUser.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysUser.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：SysUser.remarks
    ],
  };
