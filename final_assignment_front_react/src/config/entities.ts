import type { EntityConfigs } from './entityTypes';
import { config as driversConfig } from "./entities/drivers";
import { config as vehiclesConfig } from "./entities/vehicles";
import { config as offensesConfig } from "./entities/offenses";
import { config as deductionsConfig } from "./entities/deductions";
import { config as finesConfig } from "./entities/fines";
import { config as paymentsConfig } from "./entities/payments";
import { config as offenseTypesConfig } from "./entities/offense-types";
import { config as appealsConfig } from "./entities/appeals";
import { config as progressConfig } from "./entities/progress";
import { config as usersConfig } from "./entities/users";
import { config as rolesConfig } from "./entities/roles";
import { config as permissionsConfig } from "./entities/permissions";
import { config as systemSettingsConfig } from "./entities/system-settings";
import { config as backupsConfig } from "./entities/backups";
import { config as loginLogsConfig } from "./entities/login-logs";
import { config as operationLogsConfig } from "./entities/operation-logs";
import { config as systemLogsConfig } from "./entities/system-logs";
export const entityConfigs: EntityConfigs = {
  drivers: driversConfig,
  vehicles: vehiclesConfig,
  offenses: offensesConfig,
  deductions: deductionsConfig,
  fines: finesConfig,
  payments: paymentsConfig,
  offenseTypes: offenseTypesConfig,
  appeals: appealsConfig,
  progress: progressConfig,
  users: usersConfig,
  roles: rolesConfig,
  permissions: permissionsConfig,
  systemSettings: systemSettingsConfig,
  backups: backupsConfig,
  loginLogs: loginLogsConfig,
  operationLogs: operationLogsConfig,
  systemLogs: systemLogsConfig
};
