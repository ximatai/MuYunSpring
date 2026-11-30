<script setup lang="ts">
import { computed, onErrorCaptured, ref, shallowRef, toRaw, watch } from 'vue';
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
}>();

const language = useLanguageContext();
const hostComponent = computed(() => toRaw(props.section.component));
const rows = shallowRef<readonly NotificationSectionItem[]>();
const failed = ref(false);
const loading = ref(false);
const retryRevision = ref(0);
onErrorCaptured(() => {
  failed.value = true;
  return false;
});

watch(
  [() => props.section, () => props.refreshRevision, retryRevision, language.languageTag],
  async ([section], _, onCleanup) => {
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
  <ul v-else-if="rows?.length" class="notification-preview-list">
    <li v-for="item in rows" :key="item.key">
      <component
        :is="item.route && openRoute ? 'button' : 'div'"
        class="notification-preview-row"
        :class="{ 'notification-preview-action': item.route && openRoute }"
        :type="item.route && openRoute ? 'button' : undefined"
        :aria-label="item.route && openRoute ? item.title : undefined"
        @click="item.route && openRoute?.(item.route)"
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
        <UiIcon
          v-if="item.route && openRoute"
          class="notification-preview-chevron"
          name="right"
          aria-hidden="true"
        />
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
