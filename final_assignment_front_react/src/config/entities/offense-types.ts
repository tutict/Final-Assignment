import type { EntityConfigs } from '../entityTypes';
import { API_PATHS } from '../../constants/apiPaths';

export const config: EntityConfigs["offenseTypes"] = {
    key: 'offenseTypes',
    label: '违法类型字典',
    basePath: API_PATHS.OFFENSE_TYPES,
    idField: 'typeId',
    displayFields: ['offenseName', 'offenseCode', 'category', 'standardFineAmount', 'deductedPoints', 'severityLevel', 'status', 'typeId'],
    editableFields: ['offenseCode', 'offenseName', 'category', 'description', 'standardFineAmount', 'minFineAmount', 'maxFineAmount', 'deductedPoints', 'detentionDays', 'licenseSuspensionDays', 'severityLevel', 'legalBasis', 'status', 'remarks'],
    fields: [
      { name: 'typeId', type: 'int', readOnly: true },
      // 后端字段：typeId | 来源：OffenseTypeDict.typeId
      // 标识/关联字段，写入时需以后端约束为准
      { name: 'offenseCode', type: 'String' },
      // 后端字段：offenseCode | 来源：OffenseTypeDict.offenseCode
      { name: 'offenseName', type: 'String' },
      // 后端字段：offenseName | 来源：OffenseTypeDict.offenseName
      { name: 'category', type: 'String' },
      // 后端字段：category | 来源：OffenseTypeDict.category
      { name: 'description', type: 'String' },
      // 后端字段：description | 来源：OffenseTypeDict.description
      { name: 'standardFineAmount', type: 'double' },
      // 后端字段：standardFineAmount | 来源：OffenseTypeDict.standardFineAmount
      { name: 'minFineAmount', type: 'double' },
      // 后端字段：minFineAmount | 来源：OffenseTypeDict.minFineAmount
      { name: 'maxFineAmount', type: 'double' },
      // 后端字段：maxFineAmount | 来源：OffenseTypeDict.maxFineAmount
      { name: 'deductedPoints', type: 'int' },
      // 后端字段：deductedPoints | 来源：OffenseTypeDict.deductedPoints
      { name: 'detentionDays', type: 'int' },
      // 后端字段：detentionDays | 来源：OffenseTypeDict.detentionDays
      { name: 'licenseSuspensionDays', type: 'int' },
      // 后端字段：licenseSuspensionDays | 来源：OffenseTypeDict.licenseSuspensionDays
      { name: 'severityLevel', type: 'String' },
      // 后端字段：severityLevel | 枚举：Minor / Moderate / Severe / Critical
      // 违法严重程度，通常影响默认罚款和扣分展示
      { name: 'legalBasis', type: 'String' },
      // 后端字段：legalBasis | 来源：OffenseTypeDict.legalBasis
      { name: 'status', type: 'String' },
      // 后端字段：status | 来源：OffenseTypeDict.status
      // 状态字段，枚举含义随实体不同，需避免跨实体复用
      { name: 'createdAt', type: 'DateTime', readOnly: true },
      // 后端字段：createdAt | 来源：OffenseTypeDict.createdAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'updatedAt', type: 'DateTime', readOnly: true },
      // 后端字段：updatedAt | 来源：OffenseTypeDict.updatedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'deletedAt', type: 'DateTime' },
      // 后端字段：deletedAt | 来源：OffenseTypeDict.deletedAt
      // @readonly 审计时间字段，由后端生成或维护
      { name: 'remarks', type: 'String' },
      // 后端字段：remarks | 来源：OffenseTypeDict.remarks
    ],
  };
