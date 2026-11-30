<script setup lang="ts">
import { computed, ref } from 'vue';
import { useModuleHttpClient } from '@muyun/web-core';
import AnnouncementBoard from '@/platform-workbench/announcement/AnnouncementBoard.vue';
import {
  announcementSectionKey,
  createAnnouncementClient,
} from '@/platform-workbench/announcement/announcementClient';
import { useCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { usePageNotificationSectionChange } from '@/platform-admin-runtime/pageRealtime';

const client = createAnnouncementClient(useModuleHttpClient());
const currentUser = useCurrentUserContext();
const identity = computed(() => JSON.stringify([currentUser?.value?.tenantId, currentUser?.value?.userId]));
const refreshRevision = ref(0);
function refresh() {
  refreshRevision.value++;
}
usePageNotificationSectionChange({
  sectionKey: announcementSectionKey,
  tenantId: () => currentUser?.value?.tenantId,
  handler: refresh,
  onReconnect: refresh,
});
</script>

<template>
  <AnnouncementBoard
    :key="identity"
    class="announcement-board-view"
    :client="client"
    :refresh-revision="refreshRevision"
  />
</template>

<style scoped>
.announcement-board-view {
  width: min(100%, 56rem);
  margin-inline: auto;
  box-sizing: border-box;
  padding: var(--muyun-management-panel-padding-inline, 12px);
}
</style>
