<script setup lang="ts">
import { computed, useId } from 'vue';
import type { WebBusinessNotification } from '@muyun/web-contracts';
import {
  formatPlatformDateTime,
  isBusinessNotificationTime,
  useLanguageContext,
  usePlatformTimeZoneContext,
} from '@muyun/web-core';

const props = defineProps<{
  notification: Pick<WebBusinessNotification, 'occurredAt' | 'receivedAt'>;
}>();
const language = useLanguageContext();
const timeZone = usePlatformTimeZoneContext();
const labelId = useId();
const occurred = computed(() => isBusinessNotificationTime(props.notification.occurredAt));
const label = computed(() =>
  occurred.value
    ? language.t('platform.notifications.occurred-at', '发生时间')
    : language.t('platform.notifications.received-at', '接收时间'),
);
const display = computed(() =>
  formatPlatformDateTime(occurred.value ? props.notification.occurredAt : props.notification.receivedAt, {
    language,
    timeZone: timeZone?.value,
  }),
);
</script>

<template>
  <span v-if="display.valid">
    <time :datetime="display.datetime" :title="`${label}\n${display.title}`" :aria-describedby="labelId">
      {{ display.text }}
    </time>
    <span :id="labelId" hidden>{{ label }}</span>
  </span>
</template>
