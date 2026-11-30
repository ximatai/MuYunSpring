<script setup lang="ts">
import { computed } from 'vue';
import type { NotificationSectionPanelProps } from '@ximatai/muyun-web-app';
import { demoAlerts } from '../fixtures/safetyAlerts';

const props = defineProps<{
  context: NotificationSectionPanelProps['context'];
  refreshRevision: NotificationSectionPanelProps['refreshRevision'];
  invalidate: NotificationSectionPanelProps['invalidate'];
}>();
const alerts = computed(() => demoAlerts(props.context.currentUser.tenantId));
</script>

<template>
  <ul v-if="alerts.length">
    <li v-for="alert in alerts" :key="alert.id">{{ context.language.t(alert.textKey) }}</li>
  </ul>
  <p v-else>{{ context.language.t('business.example.safety-alerts-empty') }}</p>
</template>
