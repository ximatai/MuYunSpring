import { expect, it } from 'vitest';
import { createLanguageContext } from '@muyun/web-core';
import {
  applyShortcut,
  changeScope,
  createPermissionDraft,
  setGranted,
  summarizePermissions,
  validScope,
} from '@/views/rolePermissionDraft';
import { changesForPerson, direct } from '@/views/roleMembership';
import { rolePresentation } from '@/views/rolePresentation';
import { workspace, assignment } from './roleFixtures';

it('starts re-enabled permissions at current-tenant defaults and never revives old reference settings', () => {
  const model = workspace();
  const old = model.matrix!.modules[5]!.actions.find((a) => a.actionCode === 'view')!;
  Object.assign(old, {
    tenantScopePolicy: 'allTenants',
    dataScopePolicy: 'referenceDependency',
    referenceFieldId: 'previous',
    referenceActionCode: 'view',
  });
  const draft = createPermissionDraft(model)!;
  const row = draft.rows.find((r) => r.moduleAlias === old.moduleAlias)!;
  const action = row.actions.find((a) => a.actionCode === 'view')!;
  setGranted(draft, action, true);
  expect(summarizePermissions(draft).actions).toEqual([
    {
      moduleAlias: 'sales.m5',
      actionCode: 'view',
      granted: true,
      tenantScopePolicy: 'currentTenant',
      dataScopePolicy: 'roleDefault',
    },
  ]);
  expect(old.tenantScopePolicy).toBe('allTenants');
  setGranted(draft, action, false);
  expect(summarizePermissions(draft).dirty).toBe(false);
});
it('limits batch shortcuts to declared actions and reviews changes to all inherited scopes, including sensitive grants', () => {
  const draft = createPermissionDraft(workspace())!;
  const rows = draft.rows.filter((r) => ['sales.m5', 'sales.m6'].includes(r.moduleAlias));
  const row = rows[0]!;
  const exported = row.actions.find((a) => a.actionCode === 'export')!;
  exported.shortcut = 'read';
  applyShortcut(draft, rows, 'edit');
  const first = summarizePermissions(draft);
  expect(first.added).toBe(8);
  expect(
    first.actions.some(
      (a) => a.actionCode === 'export' || a.actionCode === 'reference' || a.actionCode === 'delete',
    ),
  ).toBe(false);
  expect(first.actions.find((a) => a.actionCode === 'menu')).not.toHaveProperty('dataScopePolicy');
  expect(first.sensitive).toBe(false);
  setGranted(draft, exported, true);
  expect(summarizePermissions(draft).sensitive).toBe(true);
  applyShortcut(draft, rows, 'clear');
  expect(summarizePermissions(draft).dirty).toBe(false);
  draft.defaults.update = 'all';
  const change = summarizePermissions(draft);
  expect(change.actions).toEqual([]);
  expect(change.inherited).toBe(2);
  expect([...change.modules]).toEqual(['sales.m0', 'sales.m2']);
  expect(change.inheritedModules[0]!.actions[0]!.actionCode).toBe('update');
  expect(change.sensitive).toBe(true);
  expect(change.update).toEqual({
    version: 4,
    defaults: { read: 'department', update: 'all', delete: 'owner' },
  });
});
it('requires complete exceptions, clears reference IDs on a policy change and restores the initial grant after a toggle', () => {
  const draft = createPermissionDraft(workspace())!;
  const row = draft.rows.find((r) => r.moduleAlias === 'sales.m1')!;
  const action = row.actions.find((a) => a.actionCode === 'approve')!;
  setGranted(draft, action, true);
  expect(summarizePermissions(draft).invalid).toEqual([action]);
  changeScope(action, 'roleDefault');
  expect(validScope(action, draft)).toBe(false);
  changeScope(action, 'referenceDependency');
  expect(validScope(action, draft)).toBe(false);
  changeScope(action, 'referenceDependency', {
    referenceFieldId: 'customer',
    referenceActionCode: 'view',
    title: '客户',
    targetModuleTitle: '客户',
    targetModuleAlias: 'sales.m0',
    referenceActionTitle: '查看',
  });
  expect(summarizePermissions(draft).actions[0]).toMatchObject({
    referenceFieldId: 'customer',
    referenceActionCode: 'view',
  });
  changeScope(action, 'owner');
  expect(summarizePermissions(draft).actions[0]).not.toHaveProperty('referenceFieldId');
  const update = row.actions.find((a) => a.actionCode === 'update')!;
  setGranted(draft, update, false);
  setGranted(draft, update, true);
  expect(update.dataScopePolicy).toBe('department');
  const { scopeLabel } = rolePresentation(createLanguageContext({ languageTag: 'zh-CN' }));
  expect(
    scopeLabel({ ...update, dataScopePolicy: 'all', tenantScopePolicy: 'allTenants' }, draft.defaults),
  ).toBe('全部数据 · 跨租户');
});
it('does not conflate manual, inherited, managed and directory assignments for one position', () => {
  const rows = [
    assignment(),
    assignment({ source: 'directory', grantId: 'sync' }),
    assignment({ grantId: 'inherited', groupId: 'group' }),
    assignment({ roleId: 'managed', systemManaged: true }),
    assignment({ type: 'account', roleId: 'account' }),
  ];
  expect(rows.filter(direct).map((r) => r.roleId)).toEqual(['sales', 'account']);
  expect(
    changesForPerson(
      rows,
      'employment',
      new Map([['pos1', ['auditor', 'auditor', 'unknown']]]),
      new Set(['sales', 'auditor', 'managed', 'account']),
    ),
  ).toEqual([
    { roleId: 'sales', subjectId: 'pos1', removeGrantId: 'grant1', grantVersion: 0 },
    { roleId: 'auditor', subjectId: 'pos1' },
  ]);
});

it('counts each direct edit once and separates the remaining effects of a changed default', () => {
  const draft = createPermissionDraft(workspace())!;
  const view = (id: number) =>
    draft.rows
      .find((row) => row.moduleAlias === 'sales.m' + id)!
      .actions.find((action) => action.actionCode === 'view')!;
  draft.defaults.read = 'all';
  setGranted(draft, view(3), true);
  setGranted(draft, view(1), false);
  changeScope(view(0), 'owner');
  const summary = summarizePermissions(draft);
  expect(summary).toMatchObject({
    added: 1,
    removed: 1,
    modified: 1,
    defaults: ['read'],
    inherited: 2,
    sensitive: true,
  });
  expect(summary.inheritedModules.map(({ row }) => row.moduleAlias)).toEqual(['sales.m4', 'sales.m2']);
  expect(summary.actions).toHaveLength(3);
  expect(summary.modules.size).toBe(5);
});
