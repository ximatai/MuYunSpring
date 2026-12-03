import { defineComponent, h, type Component, type PropType } from 'vue';
import type { ModulePageDrawerContext, ModulePageEnhancement } from '@muyun/dynamic-page-runtime';
import DirectoryPolicyDrawer from './federation/DirectoryPolicyDrawer.vue';
import ImportedDirectoryPolicyDrawer from './federation/ImportedDirectoryPolicyDrawer.vue';
import ExternalIdentityReclaimDrawer from './federation/ExternalIdentityReclaimDrawer.vue';
import JoinApplicationReviewDrawer from './federation/JoinApplicationReviewDrawer.vue';
import DirectorySyncSummary from './federation/DirectorySyncSummary.vue';
import IdentityProviderFields from './federation/IdentityProviderFields.vue';

export const identityProviderPageEnhancement: ModulePageEnhancement = {
  id: 'iam-identity-provider-fields',
  target: { moduleAlias: 'iam.identity_provider' },
  form: {
    contributions: [
      {
        key: 'identity-provider-fields',
        component: IdentityProviderFields,
        location: { surface: 'record-card', section: 'before-fields' },
      },
    ],
    fieldPolicies: [
      'id',
      'title',
      'providerType',
      'externalEnterpriseId',
      'identityNamespace',
      'clientId',
      'clientSecretEnvironmentVariable',
      'configuration',
    ].map((fieldName) => ({ fieldName, visible: () => false })),
  },
};

function actionSurface(component: Component, action: string) {
  return defineComponent({
    props: { context: { type: Object as PropType<ModulePageDrawerContext>, required: true } },
    setup: (props) => () => h(component, { context: props.context as ModulePageDrawerContext, action }),
  });
}

export const externalIdentityReclaimPageEnhancement: ModulePageEnhancement = {
  id: 'iam-external-identity-reclaim',
  target: { moduleAlias: 'iam.external_identity' },
  list: {
    actions: [
      {
        key: 'reclaim-external-identities',
        actionCode: 'reclaim',
        title: '批量回收绑定',
        titleKey: 'platform.federation.reclaim-title',
        run: ({ openDrawer }) =>
          openDrawer({
            title: '批量回收绑定',
            titleKey: 'platform.federation.reclaim-title',
            width: 'wide',
            dismissal: 'explicit',
            component: ExternalIdentityReclaimDrawer,
          }),
      },
    ],
  },
};

export const tenantIdentityPolicyPageEnhancement: ModulePageEnhancement = {
  id: 'iam-directory-policy-operations',
  target: { moduleAlias: 'iam.tenant_identity_policy' },
  detail: {
    actions: [
      {
        key: 'imported-directory-policy-settings',
        actionCode: 'viewImportedSettings',
        title: '配置登录与同步',
        titleKey: 'platform.imported-policy.title',
        state: (record, context) => ({
          visible: context?.module.can('viewImportedSettings', String(record.id)) === true,
        }),
        run: ({ openDrawer }) =>
          openDrawer({
            title: '配置登录与同步',
            titleKey: 'platform.imported-policy.title',
            width: 'wide',
            dismissal: 'explicit',
            component: ImportedDirectoryPolicyDrawer,
          }),
      },
      {
        key: 'directory-preview',
        actionCode: 'preview',
        title: '预览通讯录',
        titleKey: 'platform.federation.preview',
        run: ({ openDrawer }) =>
          openDrawer({
            title: '预览通讯录',
            titleKey: 'platform.federation.preview',
            component: actionSurface(DirectoryPolicyDrawer, 'preview'),
          }),
      },
      {
        key: 'directory-synchronize',
        actionCode: 'synchronize',
        title: '立即同步',
        titleKey: 'platform.federation.synchronize',
        run: ({ openDrawer }) =>
          openDrawer({
            title: '立即同步',
            titleKey: 'platform.federation.synchronize',
            component: actionSurface(DirectoryPolicyDrawer, 'synchronize'),
          }),
      },
      {
        key: 'directory-scope-impact',
        actionCode: 'scopeImpact',
        title: '查看范围变更影响',
        titleKey: 'platform.federation.scope-impact',
        run: ({ openDrawer }) =>
          openDrawer({
            title: '查看范围变更影响',
            titleKey: 'platform.federation.scope-impact',
            component: actionSurface(DirectoryPolicyDrawer, 'scopeImpact'),
          }),
      },
    ],
  },
};

export const joinApplicationPageEnhancement: ModulePageEnhancement = {
  id: 'iam-join-application-review',
  target: { moduleAlias: 'iam.join_application' },
  detail: {
    actions: (['approve', 'reject'] as const).map((action) => ({
      key: `join-${action}`,
      actionCode: action,
      title: action === 'approve' ? '批准加入' : '拒绝加入',
      titleKey: `platform.federation.${action}`,
      state: (record) => ({ visible: record.status === 'pending' }),
      run: ({ openDrawer }) =>
        openDrawer({
          title: action === 'approve' ? '批准加入' : '拒绝加入',
          titleKey: `platform.federation.${action}`,
          component: actionSurface(JoinApplicationReviewDrawer, action),
        }),
    })),
  },
};

export const directorySyncRunPageEnhancement: ModulePageEnhancement = {
  id: 'iam-directory-run-results',
  target: { moduleAlias: 'iam.directory_sync_run' },
  detail: {
    sections: [
      {
        key: 'directory-results',
        title: '同步统计',
        titleKey: 'platform.federation.summary',
        component: DirectorySyncSummary,
      },
    ],
  },
};
