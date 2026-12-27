<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { presentPlatformError } from '@muyun/platform-components';
import { UiButton, UiInput, UiSpin, confirmAction } from '@muyun/vue-ui-antdv';

interface Entry {
  moduleAlias: string;
  title: string;
  restrictedAt?: string;
  restrictedTitle?: string;
  issuerTitle?: string;
  editable: boolean;
  version: number;
}
interface Overview {
  modules: Entry[];
  affectedOrganizations: number;
}
const props = defineProps<{ context: ModulePageDrawerContext }>();
const language = useLanguageContext();
const t = language.t;
const overview = ref<Overview>();
const busy = ref(false);
const filter = ref('');
const id = String(props.context.record?.id);
const status = ref('all');
const filters = computed(() => [
  { key: 'all', title: t('platform.organization.all', '全部') },
  { key: 'open', title: t('platform.organization.open', '已开放') },
  { key: 'restricted', title: t('platform.organization.restricted', '已限制') },
  { key: 'inherited', title: t('platform.organization.inherited', '上级限制') },
]);
function state(row: Entry) {
  return !row.restrictedAt ? 'open' : row.editable ? 'restricted' : 'inherited';
}
const entries = computed(() =>
  overview.value?.modules.filter(
    (row) =>
      (status.value === 'all' || status.value === state(row)) &&
      [row.title, row.moduleAlias].join(' ').toLowerCase().includes(filter.value.trim().toLowerCase()),
  ),
);
async function load(row?: Entry) {
  if (busy.value || (row && !row.editable)) return;
  busy.value = true;
  try {
    if (
      row &&
      !(await confirmAction(
        {
          title: row.restrictedAt
            ? t('platform.organization.restore', '恢复开放')
            : t('platform.organization.restrict', '限制使用'),
          content: t(
            'platform.organization.impact',
            '「{target}」及其下级将重新计算「{module}」的访问权限，涉及 {count} 个机构。现有角色分配保留。',
            {
              target: String(props.context.record?.title || id),
              module: row.title,
              count: overview.value?.affectedOrganizations ?? 0,
            },
          ),
          danger: !row.restrictedAt,
        },
        language,
      ))
    )
      return;
    overview.value = await props.context.module.http.request<Overview>({
      path: `/iam.organization/${encodeURIComponent(id)}/module-access`,
      ...(row
        ? {
            method: 'POST',
            body: { moduleAlias: row.moduleAlias, restrict: !row.restrictedAt, version: row.version },
          }
        : {}),
    });
  } catch (error) {
    overview.value = undefined;
    presentPlatformError(error, { language, source: 'organization-modules', phase: 'action' });
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
</script>
<template>
  <section>
    <h3>{{ context.record?.title }}</h3>
    <p>{{ t('platform.organization.hint', '默认继承上级开放范围。开放模块后，成员仍需相应的业务权限。') }}</p>
    <UiInput v-model:value="filter" :placeholder="t('platform.organization.find', '搜索模块名称或别名')" />
    <div class="filters">
      <button
        v-for="item in filters"
        :key="item.key"
        type="button"
        :aria-pressed="status === item.key"
        @click="status = item.key"
      >
        {{ item.title }}
      </button>
    </div>
    <UiSpin v-if="busy && !overview" />
    <UiButton v-else-if="!overview" @click="load()">{{
      t('platform.record.organization-retry', '重新加载')
    }}</UiButton>
    <p v-else-if="!entries?.length">{{ t('platform.organization.none', '没有匹配的业务模块') }}</p>
    <div v-for="row in entries" :key="row.moduleAlias" class="module-access">
      <div>
        <strong>{{ row.title }}</strong> · {{ row.moduleAlias }}
        <div class="status" :class="state(row)">
          <span>{{ filters.find((item) => item.key === state(row))?.title }}</span>
          <template v-if="row.restrictedAt">{{
            t('platform.organization.blocked', '由{issuer}限制「{target}」及其下级使用', {
              issuer: row.issuerTitle || t('platform.organization.admin', '租户管理员'),
              target: row.restrictedTitle,
            })
          }}</template>
        </div>
      </div>
      <UiButton v-if="row.editable" :disabled="busy" @click="load(row)">{{
        row.restrictedAt
          ? t('platform.organization.restore', '恢复开放')
          : t('platform.organization.restrict', '限制使用')
      }}</UiButton>
    </div>
  </section>
</template>
<style scoped>
.filters,
.status {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 8px;
}
.filters button {
  cursor: pointer;
  padding: 4px 10px;
  font: inherit;
  border-radius: 6px;
  border: 0;
  background: transparent;
  color: inherit;
}
.filters button[aria-pressed='true'] {
  background: var(--muyun-selected);
  color: var(--muyun-primary);
}
.status span {
  border-radius: 4px;
  padding: 2px 6px;
  font-size: 12px;
  background: var(--muyun-warning-soft);
  color: var(--muyun-warning-text);
}
.status.open span {
  background: var(--muyun-success-bg);
  color: var(--muyun-success-text);
}
.status.restricted span {
  background: var(--muyun-danger-bg);
  color: var(--muyun-danger-text);
}
.module-access {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-block: 12px;
  border-bottom: 1px solid var(--muyun-border);
  overflow-wrap: anywhere;
}
</style>
