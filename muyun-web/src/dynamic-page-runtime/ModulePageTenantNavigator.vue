<script setup lang="ts">
import { computed } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { ManagementExplorerColumn, TenantScopeExplorer } from '@muyun/platform-components';
import type { TenantScopeController } from './useTenantScopeController';

defineOptions({ name: 'ModulePageTenantNavigator' });
const props = defineProps<{ controller: TenantScopeController; column?: boolean }>();
const language = useLanguageContext();
const explorer = computed(() => props.controller.explorer.value);
</script>

<template>
  <ManagementExplorerColumn
    v-if="explorer && column"
    collapsible
    :title="language.t('platform.navigator.management-scope', '管理范围')"
    :has-selection="Boolean(controller.selectedId.value)"
  >
    <TenantScopeExplorer :key="explorer.key" v-bind="explorer.props" v-on="explorer.on" />
  </ManagementExplorerColumn>
  <TenantScopeExplorer v-else-if="explorer" :key="explorer.key" v-bind="explorer.props" v-on="explorer.on" />
</template>
