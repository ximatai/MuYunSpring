import { defineAsyncComponent } from 'vue';
import { createWorkspaceViewDescriptor, useWorkbenchNavigation } from '@muyun/platform-workbench';
import { useLanguageContext } from '@muyun/web-core';
import { defineWorkspaceView } from '../platform-admin-runtime/workspaceViewContract';

export interface InspectionAction {
  moduleAlias: string;
  actionCode: string;
}
export interface InspectionTarget extends Partial<InspectionAction> {
  userId: string;
  tenantId?: string;
}
export const permissionQueryWorkspaceView = defineWorkspaceView<InspectionTarget>({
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
    const { userId, tenantId, moduleAlias, actionCode } = query;
    if (typeof userId !== 'string' || !userId.trim()) return;
    if (tenantId !== undefined && (typeof tenantId !== 'string' || !tenantId.trim())) return;
    const target = { userId, ...(tenantId ? { tenantId } : {}) };
    if (moduleAlias === undefined && actionCode === undefined) return target;
    if (
      typeof moduleAlias !== 'string' ||
      !moduleAlias.trim() ||
      typeof actionCode !== 'string' ||
      !actionCode.trim()
    )
      return;
    return { ...target, moduleAlias, actionCode };
  },
});

export function usePermissionInspection() {
  const navigation = useWorkbenchNavigation();
  const language = useLanguageContext();
  function inspect(userId: string, tenantId?: string, action?: InspectionAction) {
    navigation?.openPage(
      createWorkspaceViewDescriptor(
        permissionQueryWorkspaceView,
        {
          userId,
          ...(tenantId ? { tenantId } : {}),
          ...(action ? { moduleAlias: action.moduleAlias, actionCode: action.actionCode } : {}),
        },
        'tab',
        undefined,
        language,
      ),
    );
  }
  return { canNavigate: !!navigation, inspect };
}
