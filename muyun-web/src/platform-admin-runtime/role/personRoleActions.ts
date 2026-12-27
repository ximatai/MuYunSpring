import type {
  ModulePageActionStateContext,
  ModulePageRecordActionContribution,
} from '@muyun/dynamic-page-runtime';
import { platformLanguageContext } from '@muyun/web-core';
import type { RoleAssignmentType } from '@muyun/web-contracts';
import { personRoleTitles } from '../../views/roleMembership';
import {
  presentPlatformError,
  presentPlatformMessage,
  type QueryListRecord,
} from '@muyun/platform-components';
import { permissionQueryWorkspaceView } from '../../views/permissionQueryWorkspaceView';
import { createRoleGrantClient } from '../../views/roleGrantClient';
import PersonRolesDrawer from './PersonRolesDrawer.vue';

function tenantPerson(record: QueryListRecord, context?: ModulePageActionStateContext) {
  if (!record.id) return false;
  if (context?.module.moduleAlias !== 'iam.user' || !context.currentUser?.system) return true;
  return !!record.tenantId || !!context.scope?.record?.id;
}

export const personRoleActions = (type: RoleAssignmentType): ModulePageRecordActionContribution[] => [
  {
    key: 'person-roles',
    ...personRoleTitles[type],
    iconName: 'safety',
    actionCode: 'manageRoles',
    state: (record, context) => ({ visible: tenantPerson(record, context) }),
    run({ openDrawer, module, record }) {
      if (!record.id || module.can('manageRoles', String(record.id)) !== true) return;
      openDrawer({
        ...personRoleTitles[type],
        component: PersonRolesDrawer,
        // All dismissal paths still run the extension's pending-save and unsaved-change guards.
        dismissal: 'dismissible',
        width: 'standard',
      });
    },
  },
  {
    key: 'person-permission-inspection',
    title: '权限查询',
    titleKey: 'platform.role.inspection',
    iconName: 'search',
    actionCode: 'manageRoles',
    state: (record, context) => ({ visible: tenantPerson(record, context) && record.enabled !== false }),
    async run({ openWorkspaceTab, module, record }) {
      const id = String(record.id ?? '');
      if (!id || record.enabled === false || module.can('manageRoles', id) !== true) return;
      const language = platformLanguageContext;
      try {
        const account = module.moduleAlias === 'iam.user';
        const info =
          account && record.tenantId
            ? undefined
            : await createRoleGrantClient(module.http).personRoles(id, account ? 'account' : 'employment');
        const userId = account ? id : info?.userId;
        const tenantId = info?.tenantId ?? String(record.tenantId ?? '');
        if (!userId) {
          presentPlatformMessage(language.t('platform.role.no-account', '此职员尚未绑定有效账号。'), {
            language,
            source: 'person-roles',
            phase: 'validation',
          });
          return;
        }
        openWorkspaceTab(permissionQueryWorkspaceView, { userId, ...(tenantId ? { tenantId } : {}) });
      } catch (cause) {
        presentPlatformError(cause, { language, source: 'person-roles', phase: 'load' });
      }
    },
  },
];
