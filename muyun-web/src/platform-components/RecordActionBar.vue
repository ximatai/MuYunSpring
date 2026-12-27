<script setup lang="ts">
import { showSuccessMessage, UiModal } from '@muyun/vue-ui-antdv';
import { useLanguageContext, type ModuleContext } from '@muyun/web-core';
import { computed, ref, watch, watchEffect } from 'vue';

import AdaptiveHeaderActionBar from './AdaptiveHeaderActionBar.vue';
import { resolveRecordActions, type RecordActionItem } from './recordActionBarModel';

const language = useLanguageContext();

defineOptions({ name: 'RecordActionBar', inheritAttrs: false });

const props = withDefaults(
  defineProps<{
    context: ModuleContext<unknown>;
    actions: RecordActionItem[];
    recordId?: string;
    /** A host-verified, restorable detail link. */
    recordLink?: string;
    loading?: boolean;
    size?: 'default' | 'compact';
  }>(),
  {
    recordId: undefined,
    recordLink: undefined,
    loading: false,
    size: 'default',
  },
);

const emit = defineEmits<{
  action: [action: RecordActionItem, event: MouseEvent];
}>();

const recordActionAvailabilityLoading = ref(false);
let recordActionAvailabilitySequence = 0;

watch(
  [() => props.context, () => props.recordId],
  async ([, recordId]) => {
    const sequence = ++recordActionAvailabilitySequence;
    if (!recordId) {
      recordActionAvailabilityLoading.value = false;
      return;
    }
    recordActionAvailabilityLoading.value = true;
    try {
      await props.context.recordActions(recordId);
    } catch {
      // Action execution still performs backend checks; keep availability loading errors non-blocking here.
    } finally {
      if (sequence === recordActionAvailabilitySequence) {
        recordActionAvailabilityLoading.value = false;
      }
    }
  },
  { immediate: true },
);

watchEffect(() => {
  for (const action of props.actions) {
    if (action.authorizationContext && action.authorizationRecordId) {
      action.authorizationContext.recordActions(action.authorizationRecordId).catch(() => {
        // Action execution still performs backend checks; keep authorization loading errors non-blocking here.
      });
    }
  }
});

const actionAvailabilityReason = computed(() =>
  language.t('platform.screen.RecordActionBar.checking-action-availability', '正在校验操作可用性'),
);
function actionLevelOf(action: RecordActionItem) {
  if (action.actionLevel) return action.actionLevel;
  if (action.primary) return 'primary';
  // Deletion is a platform-standard destructive operation. Business-injected
  // actions stay standard unless their declaration explicitly assigns a level.
  const operation = (action.actionCode ?? action.key)?.split('_').at(-1);
  return operation === 'delete' ? 'secondary' : 'standard';
}
const resolvedActions = computed(() => {
  const actions = recordActionAvailabilityLoading.value
    ? props.actions.map((action) =>
        action.actionCode
          ? {
              ...action,
              disabled: true,
              disabledReason: action.disabledReason ?? actionAvailabilityReason.value,
            }
          : action,
      )
    : props.actions;
  const withLink: RecordActionItem[] =
    props.recordLink && props.recordId
      ? [
          ...actions,
          {
            key: '__platform-copy-link',
            title: language.t('platform.action.copy-record-link', '复制详情链接'),
            actionLevel: 'secondary',
          },
        ]
      : actions;
  return resolveRecordActions(props.context, withLink, props.loading, props.recordId, language);
});

const manualLink = ref<string>();
async function copyLink() {
  const url = props.recordLink;
  if (!url) return;
  try {
    await navigator.clipboard.writeText(url);
    showSuccessMessage(language.t('platform.action.record-link-copied', '已复制详情链接'));
  } catch {
    if (url === props.recordLink) manualLink.value = url;
  }
}
watch(
  () => props.recordLink,
  () => {
    manualLink.value = undefined;
  },
);
function handleClick(action: RecordActionItem, event: MouseEvent) {
  if (action.key === '__platform-copy-link' && props.recordLink) {
    void copyLink();
    return;
  }
  emit('action', action, event);
}
</script>

<template>
  <AdaptiveHeaderActionBar
    v-bind="$attrs"
    class="record-action-bar"
    :class="{ compact: size === 'compact' }"
    :actions="
      resolvedActions.map((action) => ({
        ...action,
        level: actionLevelOf(action),
        disabledReason: action.disabledReason ?? action.reason,
      }))
    "
    @action="(action, event) => handleClick(action as RecordActionItem, event)"
  />
  <UiModal
    v-if="manualLink && manualLink === recordLink"
    open
    :title="
      language.t('platform.action.copy-record-link-manually', '浏览器未允许自动复制，请手动复制详情链接')
    "
    @confirm="manualLink = undefined"
    @cancel="manualLink = undefined"
  >
    <p style="overflow-wrap: anywhere; user-select: all">{{ manualLink }}</p>
  </UiModal>
</template>

<style scoped>
.record-action-bar {
  min-width: 0;
}

.record-action-bar.compact {
  gap: 4px;
}

.record-action-bar.compact :deep(.ant-btn) {
  min-width: 0;
  height: 26px;
  padding: 0 8px;
  font-size: 12px;
}

.record-action-bar.compact :deep(.ant-btn-icon) {
  font-size: 12px;
}
</style>
