import { personRoleActions } from './role/personRoleActions';
import type { ModulePageEnhancement } from '@muyun/dynamic-page-runtime';
import EmployeeAccountDrawer from './employee/EmployeeAccountDrawer.vue';

/** The standard employee detail delegates account provisioning and role assignments to IAM actions. */
export const employeeModulePageEnhancement: ModulePageEnhancement = {
  id: 'iam-employee-account-drawer',
  target: { moduleAlias: 'iam.employee' },
  detail: {
    actions: [
      ...personRoleActions('employment'),
      {
        key: 'employee-account',
        title: '设置账号',
        titleKey: 'platform.entry.set-up-account',
        state: () => ({ visible: true }),
        run({ module, record, openDrawer }) {
          const id = record.id == null ? undefined : String(record.id);
          if (!id || module.can('employeeAccounts', id) === false) return;
          openDrawer({
            title: '设置账号',
            titleKey: 'platform.entry.set-up-account',
            width: 'standard',
            component: EmployeeAccountDrawer,
          });
        },
      },
    ],
  },
};
