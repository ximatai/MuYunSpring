<script setup lang="ts">
import { useLanguageContext, type ModuleContext } from '@muyun/web-core';
import { computed } from 'vue';
import { RecordActionBar, type RecordActionItem, type QueryListRecord } from '@muyun/platform-components';

import type { ModulePageRecordActionContribution } from './modulePageEnhancements';

const language = useLanguageContext();

defineOptions({ name: 'ModuleRecordDetailActions' });

const props = withDefaults(
  defineProps<{
    context: ModuleContext<QueryListRecord>;
    record?: QueryListRecord;
    mode: 'create' | 'edit' | 'view';
    saving?: boolean;
    formPending?: boolean;
    saveNeedsCheck?: boolean;
    checkingSave?: boolean;
    /** The action currently owning the shared detail-operation session. */
    activeActionKey?: string;
    detailLoading?: boolean;
    detailLoadFailed?: boolean;
    recycleBinActive?: boolean;
    actions?: ModulePageRecordActionContribution[];
    controls?: RecordActionItem[];
    /** Server-resolved standard action blocks, intentionally separate from frontend extensions. */
    configuredActions?: RecordActionItem[];
    /** Actions placed in the platform-owned form operation region. */
    formActions?: RecordActionItem[];
    /** Custom record views retain their own operation model. */
    showStandardViewActions?: boolean;
    managedActions?: boolean;
    /** A workspace is a secondary navigation action, not a business operation. */
    workspaceAvailable?: boolean;
    /** The host can restore this record with just its module alias and ID. */
    recordLink?: string;
    /** Tree cards may add a child from the selected parent. */
    createChildAvailable?: boolean;
    createChildDisabled?: boolean;
  }>(),
  {
    record: undefined,
    saving: false,
    formPending: false,
    saveNeedsCheck: false,
    checkingSave: false,
    activeActionKey: undefined,
    detailLoading: false,
    detailLoadFailed: false,
    recycleBinActive: false,
    actions: () => [],
    controls: () => [],
    configuredActions: () => [],
    formActions: () => [],
    showStandardViewActions: true,
    managedActions: false,
    workspaceAvailable: false,
    recordLink: undefined,
    createChildAvailable: false,
    createChildDisabled: false,
  },
);

const emit = defineEmits<{
  cancel: [];
  save: [];
  checkSave: [];
  edit: [];
  delete: [];
  openWorkspace: [];
  createChild: [];
  detailAction: [action: RecordActionItem];
}>();

const formActive = computed(() => props.mode === 'create' || props.mode === 'edit');
const recordId = computed(() => (props.record?.id == null ? undefined : String(props.record.id)));
const visibleRecordLink = computed(() =>
  props.mode === 'view' &&
  props.showStandardViewActions &&
  recordId.value &&
  !props.recycleBinActive &&
  !props.detailLoading &&
  !props.detailLoadFailed &&
  !props.saveNeedsCheck
    ? props.recordLink
    : undefined,
);
const saveAvailable = computed(() => {
  if (
    !formActive.value ||
    props.formPending ||
    props.recycleBinActive ||
    props.detailLoading ||
    props.detailLoadFailed
  ) {
    return false;
  }
  return props.context.can(props.mode === 'create' ? 'create' : 'update') === true;
});
const viewActionsActive = computed(
  () =>
    props.mode === 'view' &&
    !props.recycleBinActive &&
    props.showStandardViewActions &&
    !props.managedActions,
);
const headerActions = computed<RecordActionItem[]>(() => {
  if (props.saveNeedsCheck) {
    return [
      {
        key: '__platform-check-save',
        title: props.checkingSave
          ? language.t('platform.screen.ModuleRecordDetailActions.checking', '核实中')
          : language.t('platform.action.check-save', '核实保存结果'),
        actionLevel: 'primary',
        disabled: props.checkingSave,
        loading: props.checkingSave,
      },
    ];
  }
  if (formActive.value) {
    return [
      {
        key: '__platform-cancel',
        title: language.t('platform.action.cancel', '取消'),
        actionLevel: 'standard',
        disabled: props.saving,
      },
      ...(!props.managedActions
        ? [
            {
              key: '__platform-save',
              title: props.formPending
                ? language.t('platform.form.preparing', '正在准备表单…')
                : props.saving
                  ? language.t('platform.action.saving', '保存中')
                  : language.t('platform.action.save', '保存'),
              actionLevel: 'primary' as const,
              loading: props.saving || props.formPending,
              disabled: !saveAvailable.value,
            },
          ]
        : []),
      ...props.formActions
        .filter((action) => action.actionCode === (props.mode === 'create' ? 'create' : 'update'))
        .map((action) => ({
          ...action,
          loading: props.formPending || action.loading || action.key === props.activeActionKey,
          disabled: props.saving || !saveAvailable.value || action.disabled,
        })),
    ];
  }
  if (props.mode !== 'view' || props.recycleBinActive || props.detailLoading || props.detailLoadFailed)
    return [];
  const actions: RecordActionItem[] = [
    ...(props.workspaceAvailable
      ? [
          {
            key: '__platform-workspace',
            title: language.t(
              'platform.screen.ModuleRecordDetailActions.open-in-a-new-tab',
              '在新标签页打开',
            ),
            actionLevel: 'secondary' as const,
            iconName: 'open-in-new' as const,
          },
        ]
      : []),
    ...props.actions.map((action) => ({ ...action, disabled: props.saving || action.disabled })),
    ...(props.record ? props.controls : []).map((action) => ({
      ...action,
      disabled: props.saving || action.disabled,
    })),
    ...props.configuredActions.map((action) => ({
      ...action,
      loading: action.loading || action.key === props.activeActionKey,
      disabled: props.saving || action.disabled,
    })),
  ];
  if (props.createChildAvailable) {
    actions.push({
      key: '__platform-create-child',
      title: language.t('platform.screen.ModuleRecordDetailActions.create-child', '新建子项'),
      actionLevel: 'primary' as const,
      iconName: 'plus',
      disabled: props.createChildDisabled,
    });
  }
  if (viewActionsActive.value) {
    actions.push(
      {
        key: '__platform-edit',
        actionCode: 'update',
        title: language.t('platform.action.edit', '编辑'),
        actionLevel: 'standard',
        disabled: !props.record || props.saving,
      },
      {
        key: '__platform-delete',
        actionCode: 'delete',
        title: language.t('platform.action.delete', '删除'),
        actionLevel: 'secondary',
        danger: true,
        loading: props.activeActionKey === '__platform-delete' || props.activeActionKey === 'delete',
        disabled: !props.record || props.saving,
      },
    );
  }
  return actions;
});

function handleAction(action: RecordActionItem) {
  switch (action.key) {
    case '__platform-check-save':
      emit('checkSave');
      return;
    case '__platform-cancel':
      emit('cancel');
      return;
    case '__platform-save':
      emit('save');
      return;
    case '__platform-workspace':
      emit('openWorkspace');
      return;
    case '__platform-create-child':
      emit('createChild');
      return;
    case '__platform-edit':
      emit('edit');
      return;
    case '__platform-delete':
      emit('delete');
      return;
    default:
      emit('detailAction', action);
  }
}
</script>

<template>
  <RecordActionBar
    v-if="headerActions.length || visibleRecordLink"
    :record-link="visibleRecordLink"
    :context="context"
    :record-id="recordId"
    :actions="headerActions"
    @action="handleAction"
  />
</template>
