<script setup lang="ts">
import { computed, onErrorCaptured, onScopeDispose, ref, shallowRef, toRaw, watch } from 'vue';
import type { PageDescriptor } from '@muyun/web-contracts';
import { useLanguageContext } from '@muyun/web-core';
import NotificationEventTime from './NotificationEventTime.vue';
import { UiButton, UiEmpty, UiError, UiIcon, UiSpin } from '@muyun/vue-ui-antdv';
import type {
  NotificationSection,
  NotificationSectionContext,
  NotificationSectionItem,
} from './notificationSections';

const props = defineProps<{
  section: NotificationSection;
  context: NotificationSectionContext;
  refreshRevision: number;
  invalidate: () => void;
  openRoute?: (route: string) => void;
  openPage?: (descriptor: PageDescriptor) => void;
}>();

const language = useLanguageContext();
const hostComponent = computed(() => toRaw(props.section.component));
const rows = shallowRef<readonly NotificationSectionItem[]>();
const failed = ref(false);
const loading = ref(false);
const retryRevision = ref(0);
const opening = shallowRef<AbortController>();
const rowsWithActions = computed(() =>
  rows.value?.map((item) => ({
    item,
    actionable: item.target
      ? Boolean(props.openPage && props.section.resolveRecordTarget?.(item.target))
      : Boolean(item.route && props.openRoute),
  })),
);
onScopeDispose(() => opening.value?.abort());
onErrorCaptured(() => {
  failed.value = true;
  return false;
});

watch(
  [() => props.section, () => props.refreshRevision, retryRevision, language.languageTag],
  async ([section], _, onCleanup) => {
    opening.value?.abort();
    opening.value = undefined;
    failed.value = false;
    if (!section.loadItems) return;
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    loading.value = true;
    rows.value = undefined;
    try {
      const items = await section.loadItems({ ...props.context, signal: controller.signal });
      if (!controller.signal.aborted) rows.value = items;
    } catch {
      if (!controller.signal.aborted) failed.value = true;
    } finally {
      if (!controller.signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);

async function openItem(item: NotificationSectionItem) {
  if (!item.target) {
    if (item.route) props.openRoute?.(item.route);
    return;
  }
  const { section, refreshRevision, openPage, context } = props;
  if (!openPage || !section.loadItems || !section.resolveRecordTarget?.(item.target) || opening.value) return;
  const controller = new AbortController();
  opening.value = controller;
  const isCurrent = () =>
    !controller.signal.aborted && section === props.section && refreshRevision === props.refreshRevision;
  try {
    // The original list query rechecks source selection, item visibility and target access.
    const items = await section.loadItems({ ...context, signal: controller.signal });
    if (!isCurrent()) return;
    rows.value = items;
    const current = items.find(({ key }) => key === item.key)?.target;
    if (
      current?.moduleAlias !== item.target.moduleAlias ||
      current?.recordId !== item.target.recordId ||
      current?.workspaceView !== item.target.workspaceView
    )
      return;
    const descriptor = section.resolveRecordTarget(current);
    if (descriptor) openPage(descriptor);
  } catch {
    if (isCurrent()) {
      rows.value = undefined;
      failed.value = true;
    }
  } finally {
    if (opening.value === controller) opening.value = undefined;
  }
}
</script>

<template>
  <div v-if="failed" class="notification-content-error">
    <UiError
      :message="language.t('platform.workbench.notification.content-unavailable', '暂时无法加载板块内容')"
    />
    <UiButton size="small" @click="retryRevision++">
      {{ language.t('platform.workbench.notification.retry', '重试') }}
    </UiButton>
  </div>
  <component
    :is="hostComponent"
    v-else-if="hostComponent"
    :context="context"
    :refresh-revision="refreshRevision"
    :invalidate="invalidate"
  />
  <div v-else-if="loading" class="notification-content-loading" role="status">
    <UiSpin />
    {{ language.t('platform.workbench.notification.loading', '正在加载') }}
  </div>
  <ul v-else-if="rowsWithActions?.length" class="notification-preview-list">
    <li v-for="{ item, actionable } in rowsWithActions" :key="item.key">
      <component
        :is="actionable ? 'button' : 'div'"
        class="notification-preview-row"
        :class="{ 'notification-preview-action': actionable }"
        :type="actionable ? 'button' : undefined"
        :aria-label="actionable ? item.title : undefined"
        :aria-disabled="actionable && item.target && opening ? true : undefined"
        @click="actionable && openItem(item)"
      >
        <span class="notification-preview-copy">
          <strong class="notification-preview-title">{{ item.title }}</strong>
          <span v-if="item.description || item.occurredAt" class="notification-preview-meta">
            {{ item.description }}<template v-if="item.description && item.occurredAt"> · </template>
            <NotificationEventTime
              v-if="item.occurredAt"
              :value="item.occurredAt"
              :time-zone="context.currentUser.timeZone"
            />
          </span>
        </span>
        <UiIcon v-if="actionable" class="notification-preview-chevron" name="right" aria-hidden="true" />
      </component>
    </li>
  </ul>
  <UiEmpty
    v-else
    class="notification-content-empty"
    :description="language.t('platform.workbench.notification.empty', '暂无事项')"
  />
</template>

<style scoped src="./notificationPreviewRows.css"></style>
<style scoped>
.notification-content-error {
  display: grid;
  justify-items: start;
  padding: 6px;
  gap: 8px;
}
.notification-content-empty {
  margin-block: 10px 14px;
}
.notification-content-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 6px;
}
</style>
