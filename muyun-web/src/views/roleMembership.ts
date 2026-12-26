import type {
  RoleAssignment,
  RoleAssignmentChange,
  RoleAssignmentType,
  RoleMemberSubject,
} from '@muyun/web-contracts';
import type { LanguageContext } from '@muyun/web-core';

export function direct(row: RoleAssignment) {
  return row.source === 'manual' && !row.systemManaged && !row.groupId;
}
export function removal(row: RoleAssignment): RoleAssignmentChange {
  return { roleId: row.roleId, subjectId: row.subject.id, removeGrantId: row.grantId };
}
export function changesForPerson(
  rows: RoleAssignment[],
  type: RoleAssignmentType,
  chosen: Map<string, string[]>,
  editableIds: Set<string>,
) {
  const changes: RoleAssignmentChange[] = [];
  for (const [subjectId, ids] of chosen) {
    const current = rows.filter(
      (row) =>
        row.subject.id === subjectId && row.type === type && direct(row) && editableIds.has(row.roleId),
    );
    for (const row of current) if (!ids.includes(row.roleId)) changes.push(removal(row));
    for (const roleId of new Set(ids))
      if (editableIds.has(roleId) && !current.some((row) => row.roleId === roleId))
        changes.push({ subjectId, roleId });
  }
  return changes;
}

export function membershipLabels(language: LanguageContext) {
  const t = language.t;
  const person = (s: RoleMemberSubject) =>
    [s.employeeTitle, s.username].filter(Boolean).join(' · ') ||
    s.employeeNo ||
    t('platform.role.unknown-person', '成员已不可用');
  const job = (s: Pick<RoleMemberSubject, 'organizationTitle' | 'departmentTitle' | 'positionTitle'>) =>
    [s.organizationTitle, s.departmentTitle, s.positionTitle].filter(Boolean).join(' / ') ||
    t('platform.role.unavailable-position', '任职信息不可用');
  function source(row: RoleAssignment) {
    const parts: string[] = [];
    if (row.groupId)
      parts.push(t('platform.role.via-group', '来自角色组「{name}」', { name: row.groupTitle }));
    if (row.systemManaged) parts.push(t('platform.role.managed', '系统维护'));
    if (row.source === 'directory') parts.push(t('platform.role.directory', '目录同步'));
    else if (row.source !== 'manual') parts.push(t('platform.role.external', '外部维护'));
    if (!parts.length) parts.push(t('platform.role.direct', '直接分配'));
    return parts.join(' · ');
  }
  return { person, job, source };
}
