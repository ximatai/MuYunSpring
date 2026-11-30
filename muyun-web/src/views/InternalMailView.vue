<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useLanguageContext, useModuleHttpClient } from '@muyun/web-core';
import { UiEmpty } from '@muyun/vue-ui-antdv';
import { useWorkbenchNavigation } from '@muyun/platform-workbench';
import { usePageRoute } from '../app/pageRouteContext';
import { useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';
import { usePageNotificationSectionChange } from '../platform-admin-runtime/pageRealtime';
import InternalMailWorkspace from '../platform-admin-runtime/internal-mail/InternalMailWorkspace.vue';
import {
  createInternalMailClient,
  internalMailKey,
} from '../platform-admin-runtime/internal-mail/internalMailClient';
import {
  linkedMailBoxQueryKey,
  linkedMailQueryKey,
} from '../platform-admin-runtime/internal-mail/internalMailRoute';

const language = useLanguageContext();
const client = createInternalMailClient(useModuleHttpClient());
const route = usePageRoute();
const navigation = useWorkbenchNavigation();
const currentUser = useCurrentUserContext();
const refreshRevision = ref(0);
const identity = computed(() => {
  const user = currentUser?.value;
  return user?.tenantId ? `${user.tenantId}/${user.userId}` : undefined;
});
const linkedMailId = ref<string>();
watch(
  () => route.value.query[linkedMailQueryKey],
  (id) => {
    linkedMailId.value = typeof id === 'string' && id ? id : undefined;
  },
  { immediate: true },
);
// A restored link belongs to the page's previous identity until the new route supplies its own target.
watch(
  identity,
  () => {
    linkedMailId.value = undefined;
  },
  { flush: 'sync' },
);

const linkedMailBox = computed(() =>
  route.value.query[linkedMailBoxQueryKey] === 'sent' ? 'sent' : 'inbox',
);

usePageNotificationSectionChange({
  sectionKey: internalMailKey,
  tenantId: () => currentUser?.value?.tenantId,
  handler: refreshList,
  onReconnect: refreshList,
});

function refreshList() {
  refreshRevision.value++;
}

function returnToMailbox() {
  if (!navigation || !linkedMailId.value) return;
  const query = { ...route.value.query };
  delete query[linkedMailQueryKey];
  delete query[linkedMailBoxQueryKey];
  navigation.openRoute(route.value.path, { query });
}
</script>

<template>
  <InternalMailWorkspace
    v-if="currentUser?.tenantId"
    :key="identity"
    :client="client"
    :current-user="currentUser"
    :linked-mail-id="linkedMailId"
    :linked-mail-box="linkedMailBox"
    :refresh-revision="refreshRevision"
    @return-to-mailbox="returnToMailbox"
  />
  <UiEmpty
    v-else
    :description="language.t('platform.workbench.internal-mail.tenant-required', '请使用租户账号查看站内信')"
  />
</template>
