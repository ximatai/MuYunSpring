import type { ModulePageEnhancement } from '@muyun/dynamic-page-runtime';
import RoleScopeTree from './role/RoleScopeTree.vue';
import RoleEnumTitleCell from './role/RoleEnumTitleCell.vue';
import RoleGroupMemberFormField from './role/RoleGroupMemberFormField.vue';

/** Shared role fields for references and embedded record forms. Management lives in the role workspace. */
export const roleModulePageEnhancement: ModulePageEnhancement = {
  id: 'iam-role-scope-and-actions',
  target: { moduleAlias: 'iam.role' },
  navigator: {
    bypassListScope: true,
    extension: {
      key: 'iam-role-scope-tree',
      component: RoleScopeTree,
      selection: {
        kind: 'roleScope',
      },
    },
  },
  list: {
    cellComponents: [
      { key: 'assignmentType', cell: RoleEnumTitleCell },
      { key: 'roleKind', cell: RoleEnumTitleCell },
      { key: 'sharePolicy', cell: RoleEnumTitleCell },
    ],
  },
  form: {
    contributions: [
      {
        key: 'role-group-members',
        component: RoleGroupMemberFormField,
        location: { surface: 'record-card', fieldName: 'memberRoleIds', placement: 'after' },
      },
    ],
    fieldPolicies: [
      {
        fieldName: 'memberRoleIds',
        visible: () => false,
      },
    ],
  },
};
