import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';
import { ROLES } from '../../constants/roles';

export const config: EntityConfigs["roles"] = {
    key: 'roles',
    label: '角色管理',
    basePath: API_PATHS.ROLES,
    idField: 'roleId',
    displayFields: ['roleName', 'roleCode', 'roleType', 'dataScope', 'status', 'sortOrder', 'roleId'],
    editableFields: ['roleCode', 'roleName', 'roleType', 'roleDescription', 'dataScope', 'status', 'sortOrder', 'remarks'],
    fields: [
      { name: 'roleId', type: 'int', readOnly: true },
      // 后端字段：roleId | 来源：SysRole.roleId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'roleCode', type: 'String' },
      // 后端字段：roleCode | 来源：SysRole.roleCode
      { name: 'roleName', type: 'String' },
      // 后端字段：roleName | 来源：SysRole.roleName
      { name: 'roleType', type: 'String' },
      // 后端字段：roleType | 枚举：System / Business / Custom
      // 角色类型，影响角色治理和可编辑范围
      { name: 'roleDescription', type: 'String' },
      // 后端字段：roleDescription | 来源：SysRole.roleDescription
      { name: 'dataScope', type: 'String' },
      // 后端字段：dataScope | 枚举：All / Department / Department_And_Sub / Self / Custom
      // 数据权限范围，影响用户可见数据边界
      { name: 'status', type: 'String' },
      // 后端字段：status | 来源：SysRole.status
      // 状态字段，枚举含义随实体不同，需避免跨实体复用
      { name: 'sortOrder', type: 'int' },
      // 后端字段：sortOrder | 来源：SysRole.sortOrder
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysRole.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysRole.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：SysRole.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：SysRole.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysRole.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：SysRole.remarks
    ],
  };
