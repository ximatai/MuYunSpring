import { tenantCurrencySettingPageEnhancement } from './tenantCurrencySettingPageEnhancement';
import { workspaceViewContributions } from './workspaceViewContributions';
import { configureWorkspaceViewContributions } from '@muyun/platform-workbench';
import { configureModulePageEnhancementContributions } from '@muyun/dynamic-page-runtime';
import {
  dictionaryCategoryPageEnhancement,
  platformModuleActionPageEnhancement,
  platformModulePageEnhancement,
} from './platformModulePageEnhancement';
import { passwordPolicyPageEnhancement } from './passwordPolicyPageEnhancement';
import { passwordSecurityPageEnhancement } from './passwordSecurityPageEnhancement';
import { tenantModulePageEnhancement } from './tenantModulePageEnhancement';
import OrganizationModuleDrawer from './OrganizationModuleDrawer.vue';
import { employeeModulePageEnhancement } from './employeeModulePageEnhancement';
import { userModulePageEnhancement } from './userModulePageEnhancement';
import { scheduledActionPlanPageEnhancement } from './scheduledActionPlanPageEnhancement';
import { roleModulePageEnhancement } from './roleModulePageEnhancement';
import { jobRunPageEnhancement } from './jobRunPageEnhancement';
import {
  tenantIdentityPolicyPageEnhancement,
  joinApplicationPageEnhancement,
  directorySyncRunPageEnhancement,
  externalIdentityReclaimPageEnhancement,
  identityProviderPageEnhancement,
} from './federationPageEnhancements';

configureWorkspaceViewContributions('platform-admin-runtime', workspaceViewContributions);
// The first-party platform enhancement is a default contribution, not an App.vue
// detail. Consumer workbenches import this module too, so both hosts resolve the
// same action/metadata workspace URLs before restoring tabs.
configureModulePageEnhancementContributions('platform-admin-runtime', [
  platformModulePageEnhancement,
  dictionaryCategoryPageEnhancement,
  platformModuleActionPageEnhancement,
  passwordPolicyPageEnhancement,
  passwordSecurityPageEnhancement,
  tenantModulePageEnhancement,
  employeeModulePageEnhancement,
  {
    id: 'iam-organization-module-access',
    target: { moduleAlias: 'iam.organization' },
    detail: {
      actions: [
        {
          key: 'organization-module-access',
          actionCode: 'manageModuleAccess',
          title: '模块开放',
          titleKey: 'platform.organization.modules',
          state: (record) => ({ visible: Boolean(record.id) }),
          run({ module, record, openDrawer }) {
            if (!record.id || module.can('manageModuleAccess', String(record.id)) !== true) return;
            openDrawer({
              title: '模块开放',
              titleKey: 'platform.organization.modules',
              component: OrganizationModuleDrawer,
              width: 'standard',
            });
          },
        },
      ],
    },
  },
  userModulePageEnhancement,
  tenantCurrencySettingPageEnhancement,
  roleModulePageEnhancement,
  scheduledActionPlanPageEnhancement,
  jobRunPageEnhancement,
  tenantIdentityPolicyPageEnhancement,
  joinApplicationPageEnhancement,
  directorySyncRunPageEnhancement,
  externalIdentityReclaimPageEnhancement,
  identityProviderPageEnhancement,
]);

export {
  createWorkspaceViewDescriptor,
  createWorkspaceViewRegistry,
  dismissWorkspaceViewDescriptor,
  requestsWorkspaceView,
  resolveWorkspaceView,
  type ResolvedWorkspaceView,
  type WorkspaceViewRegistry,
} from '@muyun/platform-workbench';
export {
  defineWorkspaceView,
  type WorkspaceViewDefinition,
  type WorkspaceViewInput,
  type WorkspaceViewPresentation,
} from './workspaceViewContract';
