import type {
  RoleAssignment,
  RoleAssignmentChange,
  RoleAssignmentType,
  RoleGrantTerms,
  RoleMemberSubject,
  RoleOrigin,
  RolePermissionWorkspace,
} from '@muyun/web-contracts';
import type { LanguageContext } from '@muyun/web-core';

export const personRoleTitles = {
  account: { title: '管理账号角色', titleKey: 'platform.role.manage-account-roles' },
  employment: { title: '管理任职角色', titleKey: 'platform.role.manage-job-roles' },
} as const;

export function direct(row: RoleAssignment) {
  return row.source === 'manual' && !row.systemManaged && !row.groupId;
}
export function removal(row: RoleAssignment): RoleAssignmentChange {
  return {
    roleId: row.roleId,
    subjectId: row.subject.id,
    removeGrantId: row.grantId,
    grantVersion: row.grantVersion,
  };
}
export function selectedAssignment(
  roleId: string,
  subjectId: string,
  row?: RoleAssignment,
  terms?: RoleGrantTerms,
): RoleAssignmentChange | undefined {
  const change: RoleAssignmentChange = { roleId, subjectId };
  if (row?.grantId) {
    if (!terms || !direct(row) || !row.subject.active) return;
    change.updateGrantId = row.grantId;
    change.grantVersion = row.grantVersion;
    if (!terms.expiresAt) change.permanent = true;
  }
  if (terms?.expiresAt) change.expiresAt = terms.expiresAt;
  if (terms?.reason) change.reason = terms.reason;
  return change;
}

export function changesForPerson(
  rows: RoleAssignment[],
  type: RoleAssignmentType,
  chosen: Map<string, string[]>,
  editableIds: Set<string>,
  expectedUserId?: string,
  termsFor?: (roleId: string, subjectId: string) => RoleGrantTerms | undefined,
) {
  const changes: RoleAssignmentChange[] = [];
  for (const [subjectId, ids] of chosen) {
    const current = rows.filter(
      (row) =>
        row.subject.id === subjectId && row.type === type && direct(row) && editableIds.has(row.roleId),
    );
    for (const row of current) if (!ids.includes(row.roleId)) changes.push(removal(row));
    for (const roleId of new Set(ids)) {
      if (!editableIds.has(roleId)) continue;
      const row = current.find((entry) => entry.roleId === roleId);
      const change = selectedAssignment(roleId, subjectId, row, termsFor?.(roleId, subjectId));
      if (change) changes.push(change);
    }
  }
  if (type === 'employment' && expectedUserId)
    for (const change of changes) change.expectedUserId = expectedUserId;
  return changes;
}

export function membershipLabels(language: LanguageContext) {
  const t = language.t;
  const person = (s: RoleMemberSubject) =>
    [s.employeeTitle, s.username || s.employeeNo].filter(Boolean).join(' · ') ||
    t('platform.role.unknown-person', '成员已不可用');
  const job = (s: Pick<RoleMemberSubject, 'organizationTitle' | 'departmentTitle' | 'positionTitle'>) =>
    [s.organizationTitle, s.departmentTitle, s.positionTitle].filter(Boolean).join(' / ') ||
    t('platform.role.unavailable-position', '任职信息不可用');
  function roleNames(roles: { id: string; title: string }[], origins?: Record<string, RoleOrigin>) {
    const names = new Map(roles.map((role) => [role.id, role.title]));
    const seen = new Set<string>();
    const duplicates = new Set<string>();
    for (const title of names.values()) {
      if (seen.has(title)) duplicates.add(title);
      seen.add(title);
    }
    for (const [id, title] of names) {
      const origin = origins?.[id];
      if (!origin) continue;
      const duplicate = duplicates.has(title);
      const parts = [title];
      if (origin.ownerScopeType === 'organization') {
        const label = [origin.organizationTitle, origin.organizationCode].filter(Boolean).join(' · ');
        parts.push(label || t('platform.role.missing-org', '机构不可用（角色 {id}）', { id }));
      } else if (origin.ownerScopeType === 'platform') {
        parts.push(t('platform.role.platform-owner', '平台'));
      } else if (duplicate) parts.push(t('platform.role.tenant-owner', '当前租户'));
      if (duplicate)
        parts.push(
          origin.assignmentType === 'account'
            ? t('platform.role.by-account', '按账号分配')
            : t('platform.role.by-job', '按任职分配'),
        );
      names.set(id, parts.join(' · '));
    }
    return names;
  }
  function source(row: RoleAssignment, names?: Map<string, string>) {
    const parts: string[] = [];
    if (row.groupId)
      parts.push(
        t('platform.role.via-group', '来自角色组「{name}」', {
          name: names?.get(row.groupId) ?? row.groupTitle,
        }),
      );
    if (row.systemManaged) parts.push(t('platform.role.managed', '系统维护'));
    if (row.source === 'directory') parts.push(t('platform.role.directory', '目录同步'));
    else if (row.source !== 'manual') parts.push(t('platform.role.external', '外部维护'));
    if (!parts.length) parts.push(t('platform.role.direct', '直接分配'));
    return parts.join(' · ');
  }
  function assignmentCounts(added: number, removed: number, updated = 0): string {
    if (updated) {
      const summary = t('platform.role.updated-assignments', '调整 {count} 条', { count: updated });
      return added || removed ? [assignmentCounts(added, removed), summary].join(' · ') : summary;
    }
    if (!removed) return t('platform.role.only-additions', '新增 {count} 条', { count: added });
    if (!added) return t('platform.role.only-removals', '移除 {count} 条', { count: removed });
    return t('platform.role.members-draft', '新增 {added} · 移除 {removed}', { added, removed });
  }
  function assignmentImpact(changes: RoleAssignmentChange[]) {
    const removed = changes.filter((change) => change.removeGrantId).length;
    const updated = changes.filter((change) => change.updateGrantId).length;
    const counts = assignmentCounts(changes.length - removed - updated, removed, updated);
    return removed
      ? t('platform.role.removal-impact', '{counts}。其他来源仍可能提供相同权限。', { counts })
      : counts;
  }
  return { person, job, source, roleNames, assignmentCounts, assignmentImpact };
}

/** The shortcut names the exact action. Ambiguous roles open the account overview instead. */
export function verificationAction(definition?: RolePermissionWorkspace) {
  if (!definition) return;
  const granted = definition.matrix
    ? definition.matrix.modules.flatMap((m) => m.actions.filter((action) => action.granted))
    : definition.memberPermissions.flatMap((role) => role.actions);
  const actions = [
    ...new Map(
      granted
        .filter((a) => a.actionCode !== 'menu')
        .map((a) => [JSON.stringify([a.moduleAlias, a.actionCode]), a]),
    ).values(),
  ];
  if (actions.length === 1) return actions[0];
  const sensitive = actions.filter((a) => a.sensitive);
  if (sensitive.length === 1) return sensitive[0];
  const specific = actions.filter((a) => a.actionCode !== 'view' && a.actionCode !== 'query');
  return specific.length === 1 ? specific[0] : undefined;
}
