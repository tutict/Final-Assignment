import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["backups"] = {
    key: 'backups',
    label: '备份记录',
    basePath: API_PATHS.SYSTEM_BACKUP,
    idField: 'backupId',
    displayFields: ['backupFileName', 'backupType', 'backupHandler', 'backupTime', 'restoreStatus', 'status', 'backupId'],
    editableFields: [],
    fields: [
      { name: 'backupId', type: 'int', readOnly: true },
      // 后端字段：backupId | 来源：SysBackupRestore.backupId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'backupType', type: 'String' },
      // 后端字段：backupType | 来源：SysBackupRestore.backupType
      { name: 'backupFileName', type: 'String' },
      // 后端字段：backupFileName | 来源：SysBackupRestore.backupFileName
      { name: 'backupFilePath', type: 'String' },
      // 后端字段：backupFilePath | 来源：SysBackupRestore.backupFilePath
      { name: 'backupFileSize', type: 'int' },
      // 后端字段：backupFileSize | 来源：SysBackupRestore.backupFileSize
      { name: 'backupTime', type: 'DateTime' },
      // 后端字段：backupTime | 来源：SysBackupRestore.backupTime
      { name: 'backupDuration', type: 'int' },
      // 后端字段：backupDuration | 来源：SysBackupRestore.backupDuration
      { name: 'backupHandler', type: 'String' },
      // 后端字段：backupHandler | 来源：SysBackupRestore.backupHandler
      { name: 'restoreTime', type: 'DateTime' },
      // 后端字段：restoreTime | 来源：SysBackupRestore.restoreTime
      { name: 'restoreDuration', type: 'int' },
      // 后端字段：restoreDuration | 来源：SysBackupRestore.restoreDuration
      { name: 'restoreStatus', type: 'String' },
      // 后端字段：restoreStatus | 枚举：Success / Failed / Partial
      // 本次恢复操作状态，区别于 status 的备份记录整体状态
      { name: 'restoreHandler', type: 'String' },
      // 后端字段：restoreHandler | 来源：SysBackupRestore.restoreHandler
      { name: 'errorMessage', type: 'String' },
      // 后端字段：errorMessage | 来源：SysBackupRestore.errorMessage
      { name: 'status', type: 'String' },
      // 后端字段：status | 枚举：Success / Failed / In_Progress
      // 备份记录整体状态，区别于 restoreStatus 的恢复操作结果
      { name: 'createdTime', type: 'DateTime', readOnly: true },
      // 后端字段：createdTime | 来源：SysBackupRestore.createdTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'modifiedTime', type: 'DateTime', readOnly: true },
      // 后端字段：modifiedTime | 来源：SysBackupRestore.modifiedTime
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：SysBackupRestore.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：SysBackupRestore.remarks
    ],
  };
