<script setup lang="ts">
import { presentationLabel, useLanguageContext } from '@muyun/web-core';
import { UiButton } from '@muyun/vue-ui-antdv';
import type { WebBusinessNotification, WebBusinessNotificationAction } from '@muyun/web-contracts';
import BusinessNotificationTime from '../platform-components/BusinessNotificationTime.vue';

defineProps<{
  notifications: readonly WebBusinessNotification[];
  isActionDisabled(notice: WebBusinessNotification, action: WebBusinessNotificationAction): boolean;
  run(notice: WebBusinessNotification, action: WebBusinessNotificationAction): void;
}>();

const emit = defineEmits<{ dismiss: [id: string] }>();
const language = useLanguageContext();
</script>

<template>
  <ul class="notification-preview-list">
    <li
      v-for="notice in notifications"
      :key="notice.id"
      class="notification-preview-row immediate-notification-row"
    >
      <div class="notification-preview-copy">
        <strong class="notification-preview-title">
          {{ presentationLabel(notice.title, notice.textResources?.title, language) }}
        </strong>
        <span class="notification-preview-meta">
          {{ presentationLabel(notice.content, notice.textResources?.content, language) }}
        </span>
        <BusinessNotificationTime class="notification-preview-meta" :notification="notice" />
        <div v-if="notice.actions.length" class="notification-preview-actions">
          <UiButton
            v-for="action in notice.actions"
            :key="action.key"
            size="small"
            :disabled="isActionDisabled(notice, action)"
            @click="run(notice, action)"
          >
            {{
              presentationLabel(action.label, notice.textResources?.[`action/${action.key}/label`], language)
            }}
          </UiButton>
        </div>
      </div>
      <UiButton
        v-if="notice.dismissible"
        type="text"
        size="small"
        :aria-label="
          language.t('platform.notifications.remove-item', '移除提醒：{title}', {
            title: presentationLabel(notice.title, notice.textResources?.title, language),
          })
        "
        @click="emit('dismiss', notice.id)"
      >
        {{ language.t('platform.notifications.remove', '移除') }}
      </UiButton>
    </li>
  </ul>
</template>

<style scoped src="./notificationPreviewRows.css"></style>
<style scoped>
.immediate-notification-row {
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: start;
  column-gap: 8px;
}
.notification-preview-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
</style>
