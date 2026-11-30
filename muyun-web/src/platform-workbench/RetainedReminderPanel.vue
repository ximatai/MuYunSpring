<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue';
import { formatPlatformDateTime, normalizeError, usePlatformTimeZoneContext } from '@muyun/web-core';
import { UiButton, UiEmpty, UiError, UiSpin } from '@muyun/vue-ui-antdv';
import type { NotificationSectionPanelProps } from './notificationSections';
import { resolvePageDescriptor, type PageDescriptorResolveOptions } from './menuNavigation';
import { useWorkbenchNavigation } from './workbenchNavigation';
import type {
  RetainedReminder,
  RetainedReminderClient,
  RetainedReminderPage,
  RetainedReminderTarget,
} from './retainedReminderClient';

const props = defineProps<
  NotificationSectionPanelProps & {
    client: RetainedReminderClient;
    resolveOptions?: PageDescriptorResolveOptions;
  }
>();
const navigation = useWorkbenchNavigation();
const language = computed(() => props.context.language);
const hostTimeZone = usePlatformTimeZoneContext();
function dateTime(value: string) {
  return formatPlatformDateTime(value, {
    language: language.value,
    timeZone: props.context.currentUser.timeZone ?? hostTimeZone?.value,
    precision: 'minute',
  }).text;
}
const scope = computed(() =>
  JSON.stringify([props.context.currentUser.tenantId, props.context.currentUser.userId]),
);
const page = ref(1);
const retry = ref(0);
const result = shallowRef<RetainedReminderPage>();
const loading = ref(false);
const loadFailed = ref(false);
const actionFailed = ref(false);
const respondingTo = ref<string>();
let activeAction: AbortController | undefined;

watch(
  scope,
  () => {
    activeAction?.abort();
    respondingTo.value = undefined;
    actionFailed.value = false;
    result.value = undefined;
    page.value = 1;
  },
  { flush: 'sync' },
);

watch(
  [scope, page, retry, () => props.refreshRevision],
  async (values, _previous, onCleanup) => {
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    loading.value = true;
    loadFailed.value = false;
    try {
      const next = await props.client.list(values[1], controller.signal);
      if (controller.signal.aborted) return;
      if (next.items.length === 0 && page.value > 1) {
        page.value--;
      } else {
        result.value = next;
      }
    } catch {
      if (!controller.signal.aborted) loadFailed.value = true;
    } finally {
      if (!controller.signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);

onScopeDispose(() => activeAction?.abort());

function openSource(target: RetainedReminderTarget) {
  const descriptor = resolvePageDescriptor(
    {
      menuType: 'module',
      openMode: 'tab',
      moduleAlias: target.moduleAlias,
      pageMode: 'DETAIL',
      query: { recordId: target.recordId },
    },
    props.resolveOptions,
  );
  navigation?.openPage({
    ...descriptor,
    tabPolicy: { identity: 'by-params', closable: true, cacheable: true },
  });
}

async function respond(item: RetainedReminder, action: 'read' | 'acknowledge') {
  if (activeAction && !activeAction.signal.aborted) return;
  const controller = new AbortController();
  activeAction = controller;
  respondingTo.value = item.id;
  actionFailed.value = false;
  try {
    await props.client.respond(item, action, controller.signal);
    if (!controller.signal.aborted) props.invalidate();
  } catch (error) {
    if (controller.signal.aborted) return;
    actionFailed.value = true;
    if (normalizeError(error).status === 409) props.invalidate();
  } finally {
    if (activeAction === controller) {
      activeAction = undefined;
      respondingTo.value = undefined;
    }
  }
}
</script>

<template>
  <div class="retained-reminders">
    <template v-if="loadFailed">
      <UiError :message="language.t('platform.reminders.load-failed', '提醒加载失败，请重试。')" />
      <UiButton @click="retry++">{{ language.t('platform.workbench.notification.retry', '重试') }}</UiButton>
    </template>
    <div v-else-if="loading && !result" class="retained-reminders__status" role="status">
      <UiSpin size="small" />
      {{ language.t('platform.workbench.notification.loading', '正在加载') }}
    </div>
    <UiEmpty
      v-else-if="!result?.items.length"
      class="retained-reminders__empty"
      :description="language.t('platform.reminders.empty', '暂无业务提醒')"
    />
    <template v-else>
      <UiError
        v-if="actionFailed"
        :message="language.t('platform.reminders.action-failed', '提醒状态未更新，请根据最新内容重试。')"
      />
      <ul class="notification-preview-list" :aria-busy="loading">
        <li v-for="item in result.items" :key="item.id" class="notification-preview-row">
          <strong class="notification-preview-title">{{ item.title }}</strong>
          <div class="retained-reminders__status notification-preview-meta">
            <time :datetime="item.updatedAt">{{ dateTime(item.updatedAt) }}</time>
            <span v-if="!item.active">{{ language.t('platform.reminders.resolved', '已解除') }}</span>
            <span v-if="!item.readAt">{{ language.t('platform.reminders.unread', '未读') }}</span>
            <span v-if="item.acknowledgementPending">
              {{ language.t('platform.reminders.pending', '待知悉') }}
            </span>
            <span v-else-if="item.acknowledgedAt">
              {{ language.t('platform.reminders.acknowledged', '已知悉') }}
            </span>
          </div>
          <p class="retained-reminders__summary">{{ item.content }}</p>
          <div
            v-if="(item.target && navigation) || !item.readAt || item.acknowledgementPending"
            class="retained-reminders__actions"
          >
            <UiButton v-if="item.target && navigation" size="small" @click="openSource(item.target)">
              {{ language.t('platform.reminders.open-source', '打开来源记录') }}
            </UiButton>
            <UiButton
              v-if="!item.readAt"
              size="small"
              :disabled="loading || Boolean(respondingTo)"
              @click="respond(item, 'read')"
            >
              {{ language.t('platform.reminders.mark-read', '标为已读') }}
            </UiButton>
            <UiButton
              v-if="item.acknowledgementPending"
              size="small"
              type="primary"
              :disabled="loading || Boolean(respondingTo)"
              @click="respond(item, 'acknowledge')"
            >
              {{ language.t('platform.reminders.acknowledge', '确认知悉') }}
            </UiButton>
          </div>
        </li>
      </ul>
      <div v-if="page > 1 || result.hasMore" class="retained-reminders__actions">
        <UiButton size="small" :disabled="page === 1 || loading" @click="page--">
          {{ language.t('platform.reminders.previous', '上一页') }}
        </UiButton>
        <UiButton size="small" :disabled="!result.hasMore || loading" @click="page++">
          {{ language.t('platform.reminders.next', '下一页') }}
        </UiButton>
      </div>
    </template>
  </div>
</template>

<style scoped src="./notificationPreviewRows.css"></style>
<style scoped>
.retained-reminders {
  display: grid;
  gap: 8px;
}
.retained-reminders__summary {
  margin: 4px 0;
  color: var(--muyun-text-body);
  white-space: pre-wrap;
}
.retained-reminders__empty {
  margin-block: 10px 14px;
}
.retained-reminders__status,
.retained-reminders__actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.retained-reminders__status {
  gap: 2px 8px;
}
</style>
