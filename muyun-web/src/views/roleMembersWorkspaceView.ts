import { computed, defineAsyncComponent } from 'vue';
import { createWorkspaceViewDescriptor, useWorkbenchNavigation } from '@muyun/platform-workbench';
import { useLanguageContext } from '@muyun/web-core';
import type { RoleAssignmentType, RoleMemberSubject, RoleOrigin } from '@muyun/web-contracts';
import { defineWorkspaceView } from '../platform-admin-runtime/workspaceViewContract';
import { useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';

export interface RoleMembersTarget {
  roleId: string;
  selectionKey: string;
  memberTenantId: string;
}

export const roleMembersWorkspaceView = defineWorkspaceView<RoleMembersTarget>({
  type: 'iam.role.members',
  route: '/iam/role',
  moduleAlias: 'iam.role',
  component: defineAsyncComponent(() => import('./RoleManagementView.vue')),
  layout: 'workspace',
  routeTitle: '角色管理',
  routeTitleKey: 'platform.workspace-view.roles.route-title',
  presentations: ['tab'],
  titleKey: 'platform.role.members',
  titleOf: () => '角色成员',
  parse({ roleId, selectionKey, memberTenantId }) {
    return typeof roleId === 'string' &&
      roleId.trim() &&
      typeof selectionKey === 'string' &&
      selectionKey.trim() &&
      typeof memberTenantId === 'string' &&
      memberTenantId.trim()
      ? { roleId, selectionKey, memberTenantId }
      : undefined;
  },
});

export function useMembershipNavigation() {
  const navigation = useWorkbenchNavigation();
  const user = useCurrentUserContext();
  const language = useLanguageContext();

  const employees = computed(() => navigation?.records?.standardList('iam.employee'));
  const accounts = computed(() => navigation?.records?.standardList('iam.user'));

  function personPage(subject: RoleMemberSubject, type: RoleAssignmentType, tenantId?: string) {
    const current = user?.value;
    // A standalone record has no tenant override. Never carry an administrative tenant into it.
    if (
      !navigation?.records ||
      !current?.tenantId ||
      current.system ||
      !tenantId ||
      current.tenantId !== tenantId
    )
      return;
    const moduleAlias = type === 'employment' ? 'iam.employee' : 'iam.user';
    const id = moduleAlias === 'iam.employee' ? subject.employeeId : subject.userId;
    if (!id) return;
    const menu = moduleAlias === 'iam.employee' ? employees.value : accounts.value;
    if (!menu || navigation.canOpenMenu?.(menu) === false) return;
    return {
      title:
        moduleAlias === 'iam.employee'
          ? language.t('platform.role.employee-detail', '职员详情')
          : language.t('platform.role.account-detail', '账号详情'),
      open: () => {
        const page = navigation.records?.detail(moduleAlias, id);
        if (page) navigation.openPage({ ...page, title: subject.employeeTitle || subject.username });
      },
    };
  }
  function rolePage(roleId: string, origin: RoleOrigin | undefined, memberTenantId?: string) {
    const current = user?.value;
    if (
      !current ||
      !origin?.selectionKey ||
      !memberTenantId ||
      (!current.system && (origin.ownerScopeType === 'platform' || current.tenantId !== memberTenantId))
    )
      return;
    const menu = navigation?.records?.workspaceMenu(
      roleMembersWorkspaceView.moduleAlias,
      roleMembersWorkspaceView.route,
    );
    if (!navigation || !menu || navigation.canOpenMenu?.(menu) === false) return;
    const input = { roleId, selectionKey: origin.selectionKey, memberTenantId };
    return () =>
      navigation.openPage(
        createWorkspaceViewDescriptor(roleMembersWorkspaceView, input, 'tab', undefined, language),
      );
  }
  return { personPage, rolePage };
}
