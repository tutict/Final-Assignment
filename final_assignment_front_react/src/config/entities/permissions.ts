import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["permissions"] = {
    key: 'permissions',
    label: '权限管理',
    basePath: API_PATHS.PERMISSIONS,
    idField: 'permissionId',
    displayFields: ['permissionName', 'permissionCode', 'permissionType', 'menuPath', 'isVisible', 'status', 'sortOrder', 'permissionId'],
    editableFields: ['parentId', 'permissionCode', 'permissionName', 'permissionType', 'permissionDescription', 'menuPath', 'menuIcon', 'component', 'isVisible', 'isExternal', 'sortOrder', 'status', 'remarks'],
    fields: [
      { name: 'permissionId', type: 'int', readOnly: true },
      // 后端字段：permissionId | 来源：SysPermission.permissionId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'parentId', type: 'int' },
      // 后端字段：parentId | 来源：SysPermission.parentId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'permissionCode', type: 'String' },
      // 后端字段：permissionCode | 来源：SysPermission.permissionCode
      { name: 'permissionName', type: 'String' },
      // 后端字段：permissionName | 来源：SysPermission.permissionName
      { name: 'permissionType', type: 'String' },
      // 后端字段：permissionType | 枚举：Menu / Button / API / Data
      // 权限类型，影响菜单渲染、按钮控制和接口授权
      { name: 'permissionDescription', type: 'String' },
      // 后端字段：permissionDescription | 来源：SysPermission.permissionDescription
      { name: 'menuPath', type: 'String' },
      // 后端字段：menuPath | 来源：SysPermission.menuPath
      { name: 'menuIcon', type: 'String' },
      // 后端字段：menuIcon | 来源：SysPermission.menuIcon
      { name: 'component', type: 'String' },
      // 后端字段：component | 来源：SysPermission.component
      { name: 'apiPath', type: 'String' },
      // 后端字段：apiPath | API 权限路径
      // 与 apiMethod 共同定义接口级权限
      { name: 'apiMethod', type: 'String' },
      // 后端字段：apiMethod | 枚举：GET / POST / PUT / DELETE
      // 与 apiPath 共同定义接口级权限
      { name: 'isVisible', type: 'bool' },
      // 后端字段：isVisible | 来源：SysPermission.isVisible
      { name: 'isExternal', type: 'bool' },
      // 后端字段：isExternal | 来源：SysPermission.isExternal
      { name: 'sortOrder', type: 'int' },
      // 后端字段：sortOrder | 来源：SysPermission.sortOrder
      { name: 'status', type: 'String' },
      // 后端字段：status | 来源：SysPermission.status
      // 状态字段，枚举含义随实体不同，需避免跨实体复用
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysPermission.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysPermission.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'createdBy', type: 'String' },
      // 后端字段：createdBy | 来源：SysPermission.createdBy
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：SysPermission.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysPermission.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：SysPermission.remarks
    ],
  };
