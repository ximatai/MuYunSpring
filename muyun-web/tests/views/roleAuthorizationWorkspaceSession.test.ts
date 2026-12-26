import { assert, it } from 'vitest';
import {
  handOffRoleAuthorizationWorkspaceSession,
  takeRoleAuthorizationWorkspaceSession,
} from '@/views/roleAuthorizationWorkspaceSession.ts';

it('role authorization workspace hand-off preserves an unsaved role scopes once', () => {
  const input = { roleId: 'role-1' };
  handOffRoleAuthorizationWorkspaceSession(input, {
    selectedModuleAlias: 'iam.user',
    defaults: { read: 'organizationAndChildren', update: 'department', delete: 'owner' },
    defaultsVersion: 4,
    actionDrafts: [
      {
        moduleAlias: 'iam.user',
        actions: [{ moduleAlias: 'iam.user', actionCode: 'view', granted: true, dataAuth: false }],
      },
    ],
  });

  const restored = takeRoleAuthorizationWorkspaceSession(input);
  assert.equal(restored?.selectedModuleAlias, 'iam.user');
  assert.equal(restored?.defaults?.read, 'organizationAndChildren');
  assert.equal(restored?.defaultsVersion, 4);
  assert.equal(restored?.actionDrafts?.[0]?.actions[0]?.granted, true);
  assert.equal(takeRoleAuthorizationWorkspaceSession(input), undefined);
});
