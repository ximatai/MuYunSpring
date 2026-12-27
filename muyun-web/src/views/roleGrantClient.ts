import type {
  DataScopePolicy,
  RoleScopeDefaults,
  RoleDataScopePolicyCatalog,
  RolePermissionWorkspace,
  RoleAssignmentType,
  RoleAssignment,
  RoleMemberPerson,
  RoleAssignmentChange,
  PersonRoles,
  RolePermissionOverview,
  RolePermissionExplanation,
  UserSelectorItem,
  WebActionResultEnvelope,
  WebPageResponse,
} from '@muyun/web-contracts';
import type { HttpClient } from '@muyun/web-core';

export interface MemberSearch {
  keyword?: string;
  page?: { pageNum: number; pageSize: number };
}

export interface RolePermissionMatrixActionRequest {
  granted: boolean;
  moduleAlias: string;
  actionCode: string;
  dataScopePolicy?: DataScopePolicy;
  tenantScopePolicy?: 'currentTenant' | 'allTenants';
  referenceFieldId?: string;
  referenceActionCode?: string;
}

export function createRoleGrantClient(http: HttpClient) {
  return {
    workspace(roleId: string, organization?: string) {
      return http.request<RolePermissionWorkspace>({
        path: organization
          ? `/iam.role/shared/${encodeURIComponent(organization)}/${encodeURIComponent(roleId)}/overview`
          : `/iam.role/${encodeURIComponent(roleId)}/permissions`,
      });
    },
    copy(roleId: string, title: string, targetOrganization?: string) {
      return http.request<WebActionResultEnvelope<string> | string>({
        method: 'POST',
        path: targetOrganization
          ? `/iam.role/shared/${encodeURIComponent(targetOrganization)}/${encodeURIComponent(roleId)}/copy`
          : `/iam.role/${encodeURIComponent(roleId)}/copy`,
        body: { title },
      });
    },
    inspectionAccounts(request: MemberSearch) {
      return http.request<WebPageResponse<UserSelectorItem>>({
        method: 'POST',
        path: '/iam.permission_query/accounts',
        body: request,
      });
    },
    overview(userId: string) {
      return http.request<RolePermissionOverview>({
        path: `/iam.permission_query/overview/${encodeURIComponent(userId)}`,
      });
    },
    explain(request: { userId: string; moduleAlias: string; actionCode: string; recordId?: string }) {
      return http.request<RolePermissionExplanation>({
        method: 'POST',
        path: '/iam.role/permissions/explain',
        body: request,
      });
    },
    memberCount(roleId: string, type: RoleAssignmentType) {
      return http.request<number>({ path: `/iam.role/${encodeURIComponent(roleId)}/${type}-members/count` });
    },
    members(roleId: string, type: RoleAssignmentType, targetTenantId?: string) {
      return http.request<RoleAssignment[]>({
        path: `/iam.role/${encodeURIComponent(roleId)}/${type}-members`,
        query: targetTenantId ? { targetTenantId } : undefined,
      });
    },
    saveMembers(
      roleId: string,
      type: RoleAssignmentType,
      version: number,
      changes: RoleAssignmentChange[],
      targetTenantId?: string,
    ) {
      return http.request<WebActionResultEnvelope<number> | number>({
        method: 'POST',
        path: `/iam.role/${encodeURIComponent(roleId)}/${type}-members`,
        query: targetTenantId ? { targetTenantId } : undefined,
        body: { version, changes },
      });
    },
    employeeCandidates(roleId: string, request: MemberSearch & { targetTenantId?: string }) {
      return http.request<WebPageResponse<RoleMemberPerson>>({
        method: 'POST',
        path: `/iam.role/${encodeURIComponent(roleId)}/employment-members/candidates`,
        body: request,
      });
    },
    personRoles(personId: string, type: RoleAssignmentType) {
      return http.request<PersonRoles>({
        path: `/iam.${type === 'account' ? 'user' : 'employee'}/${encodeURIComponent(personId)}/roles`,
      });
    },
    savePersonRoles(personId: string, type: RoleAssignmentType, changes: RoleAssignmentChange[]) {
      return http.request<WebActionResultEnvelope<number> | number>({
        method: 'POST',
        path: `/iam.${type === 'account' ? 'user' : 'employee'}/${encodeURIComponent(personId)}/roles`,
        body: { changes },
      });
    },
    accountRoleCandidates(roleId: string, request: MemberSearch & { targetTenantId?: string }) {
      return http.request<WebPageResponse<UserSelectorItem>>({
        method: 'POST',
        path: `/iam.role/${encodeURIComponent(roleId)}/account-role-candidates/query`,
        body: request,
      });
    },
    replacePermissionMatrix(
      roleId: string,
      actions: RolePermissionMatrixActionRequest[],
      update: { defaults?: RoleScopeDefaults; version: number },
    ) {
      return http.request<WebActionResultEnvelope<number> | number>({
        method: 'POST',
        path: `/iam.role/permissionMatrix/${encodeURIComponent(roleId)}/replace`,
        body: { actions, ...update },
      });
    },
    dataScopePolicyCatalog(roleId: string, moduleAlias?: string) {
      return http.request<RoleDataScopePolicyCatalog>({
        path: `/iam.role/dataScopePolicyCatalog/${encodeURIComponent(roleId)}`,
        query: moduleAlias ? { moduleAlias } : undefined,
      });
    },
  };
}
