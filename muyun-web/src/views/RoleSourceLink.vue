<script setup lang="ts">
import { computed } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { UiButton } from '@muyun/vue-ui-antdv';
import type { RoleOrigin } from '@muyun/web-contracts';
import { useMembershipNavigation } from './roleMembersWorkspaceView';
const props = defineProps<{ roleId: string; tenantId?: string; origin?: RoleOrigin; title?: string }>();
const { t } = useLanguageContext();
const { rolePage } = useMembershipNavigation();
const open = computed(() => rolePage(props.roleId, props.origin, props.tenantId));
</script>
<template>
  <UiButton
    v-if="open && title"
    class="source-link"
    type="link"
    size="small"
    :aria-label="t('platform.role.open-members', '查看「{name}」的角色成员', { name: title })"
    @click="open()"
  >
    {{ title }}
  </UiButton>
  <strong v-else>{{ title }}</strong>
</template>
<style scoped>
.source-link {
  white-space: normal;
  height: auto;
  text-align: start;
  justify-content: flex-start;
  padding-inline: 0;
  min-width: 0;
  overflow-wrap: anywhere;
}
</style>
