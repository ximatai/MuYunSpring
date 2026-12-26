import { defineAsyncComponent } from 'vue';
import { createWorkspaceViewDescriptor, useWorkbenchNavigation } from '@muyun/platform-workbench';
import { useLanguageContext } from '@muyun/web-core';
import { defineWorkspaceView } from '../platform-admin-runtime/workspaceViewContract';

export const permissionQueryWorkspaceView = defineWorkspaceView<{ userId: string; tenantId?: string }>({
  type: 'iam.permissions.account',
  route: '/iam/permissions',
  moduleAlias: 'iam.permission_query',
  component: defineAsyncComponent(() => import('./PermissionQueryView.vue')),
  layout: 'workspace',
  routeTitle: '权限查询',
  routeTitleKey: 'platform.role.inspection',
  presentations: ['tab'],
  titleKey: 'platform.role.inspection',
  titleOf: () => '权限查询',
  parse(query) {
    const userId = query.userId;
    const tenantId = query.tenantId;
    return typeof userId === 'string' && userId.trim()
      ? { userId, ...(typeof tenantId === 'string' && tenantId ? { tenantId } : {}) }
      : undefined;
  },
});

export function usePermissionInspection() {
  const navigation = useWorkbenchNavigation();
  const language = useLanguageContext();
  function inspect(userId: string, tenantId?: string) {
    navigation?.openPage(
      createWorkspaceViewDescriptor(
        permissionQueryWorkspaceView,
        { userId, ...(tenantId ? { tenantId } : {}) },
        'tab',
        undefined,
        language,
      ),
    );
  }
  return { canNavigate: !!navigation, inspect };
}
