<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue';
import {
  ManagementWorkspace,
  ManagementExplorerColumn,
  TenantScopeExplorer,
  UiButton,
  useTenantScope,
  type CurrentUser,
  type HttpClient,
} from '@ximatai/muyun-web-app';

const props = defineProps<{ currentUser?: CurrentUser; http: HttpClient; overviewPath: string }>();
const { explorer, session } = useTenantScope({
  currentUser: () => props.currentUser,
  http: () => props.http,
  preferenceKey: 'business.overview',
});
const reloadKey = ref(0);
const overview = shallowRef<Record<string, unknown>>();
const loading = ref(false);
const failed = ref(false);

watch(
  [session, () => props.overviewPath, reloadKey],
  async ([scope, path], _, onCleanup) => {
    overview.value = undefined;
    failed.value = false;
    loading.value = false;
    if (!scope) return;
    // Also cancel a replaced or manually refreshed read within the same tenant session.
    const read = new AbortController();
    onCleanup(() => read.abort());
    loading.value = true;
    try {
      const result = await scope.http.request<Record<string, unknown>>({ path, signal: read.signal });
      if (!read.signal.aborted && !scope.signal.aborted) overview.value = result;
    } catch {
      if (!read.signal.aborted && !scope.signal.aborted) failed.value = true;
    } finally {
      if (!read.signal.aborted && !scope.signal.aborted) loading.value = false;
    }
  },
  { immediate: true },
);
</script>

<template>
  <ManagementWorkspace :explorer-count="explorer ? 1 : 0">
    <ManagementExplorerColumn
      v-if="explorer"
      :key="explorer.key"
      collapsible
      title="管理范围"
      :has-selection="Boolean(session)"
    >
      <TenantScopeExplorer v-bind="explorer.props" v-on="explorer.on" />
    </ManagementExplorerColumn>
    <section class="tenant-overview-example">
      <h2>业务概览</h2>
      <p v-if="!currentUser">等待身份加载</p>
      <p v-else-if="!session">{{ currentUser.system ? '请选择执行租户' : '当前身份缺少执行租户' }}</p>
      <template v-else>
        <UiButton :disabled="loading" @click="reloadKey++">刷新概览</UiButton>
        <p v-if="loading">正在加载</p>
        <p v-else-if="failed" role="alert">概览加载失败，请重试。</p>
        <pre v-else-if="overview">{{ JSON.stringify(overview, null, 2) }}</pre>
      </template>
    </section>
  </ManagementWorkspace>
</template>

<style scoped>
.tenant-overview-example {
  min-width: 0;
  padding: 16px;
  background: var(--muyun-surface);
}
</style>
