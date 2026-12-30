import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["systemSettings"] = {
    key: 'systemSettings',
    label: '系统设置',
    basePath: API_PATHS.SYSTEM_SETTINGS,
    idField: 'settingId',
    displayFields: ['systemName', 'systemVersion', 'systemDescription', 'dateFormat', 'pageSize', 'loginTimeout', 'sessionTimeout', 'modifiedTime', 'settingId'],
    editableFields: ['systemName', 'systemDescription', 'copyrightInfo', 'loginTimeout', 'sessionTimeout', 'dateFormat', 'pageSize', 'remarks'],
    fields: [
      { name: 'settingId', type: 'int', readOnly: true },
      // 后端字段：settingId | 来源：SysSettings.settingId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'settingKey', type: 'String' },
      // 后端字段：settingKey | 来源：SysSettings.settingKey
      { name: 'settingValue', type: 'String' },
      // 后端字段：settingValue | 设置值
      // @sensitive 当 isEncrypted=true 或字段含密钥/密码时，不应在前端展示原始值
      { name: 'settingType', type: 'String' },
      // 后端字段：settingType | 来源：SysSettings.settingType
      { name: 'category', type: 'String' },
      // 后端字段：category | 来源：SysSettings.category
      { name: 'description', type: 'String' },
      // 后端字段：description | 来源：SysSettings.description
      { name: 'isEncrypted', type: 'bool' },
      // 后端字段：isEncrypted | 标记 settingValue 是否加密
      // 前端应据此决定是否遮蔽 settingValue
      { name: 'isEditable', type: 'bool' },
      // 后端字段：isEditable | 来源：SysSettings.isEditable
      { name: 'sortOrder', type: 'int' },
      // 后端字段：sortOrder | 来源：SysSettings.sortOrder
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysSettings.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysSettings.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedBy', type: 'String' },
      // 后端字段：updatedBy | 来源：SysSettings.updatedBy
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysSettings.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：SysSettings.remarks
      { name: 'systemName', type: 'String' },
      // 后端字段：systemName | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'systemVersion', type: 'String' },
      // 后端字段：systemVersion | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'systemDescription', type: 'String' },
      // 后端字段：systemDescription | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'copyrightInfo', type: 'String' },
      // 后端字段：copyrightInfo | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'storagePath', type: 'String' },
      // 后端字段：storagePath | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @sensitive 可能暴露服务器路径；@todo 确认是否应前端展示
      { name: 'loginTimeout', type: 'int' },
      // 后端字段：loginTimeout | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'sessionTimeout', type: 'int' },
      // 后端字段：sessionTimeout | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'dateFormat', type: 'String' },
      // 后端字段：dateFormat | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'pageSize', type: 'int' },
      // 后端字段：pageSize | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @todo 确认是否由 settingKey/settingValue 聚合生成
      { name: 'smtpServer', type: 'String' },
      // 后端字段：smtpServer | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @sensitive 可能暴露邮件服务器配置；@todo 确认是否应前端展示
      { name: 'emailAccount', type: 'String' },
      // 后端字段：emailAccount | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @sensitive 邮件账号不应在前端展示完整原始值
      { name: 'emailPassword', type: 'String' },
      // 后端字段：emailPassword | @deprecated 聚合展示字段，后端 SysSettings 未显式声明
      // @sensitive 邮件密码/密钥不应在前端展示原始值
    ],
  };
