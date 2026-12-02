<script setup lang="ts">
import { computed, useId } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { jsonObject, statistic } from './federationPresentation';

const props = defineProps<{ record: Record<string, unknown> }>();
const { t, languageTag } = useLanguageContext();
const diagnosticHeading = useId();
const stats = computed(() => jsonObject(props.record.statisticsJson));
const format = computed(() => new Intl.NumberFormat(languageTag.value));
const status = computed(() => {
  if (props.record.resultCode === 'DIRECTORY_PARTIAL') return t('platform.directory-job.partial', '部分完成');
  switch (props.record.status) {
    case 'SUCCEEDED':
      return t('platform.directory-job.completed', '已完成');
    case 'FAILED':
      return t('platform.directory-job.failed', '运行失败');
    case 'RUNNING':
      return t('platform.directory-job.running', '运行中');
    case 'PENDING':
      return t('platform.directory-job.pending', '等候执行');
    case 'RETRY':
      return t('platform.directory-job.retry', '等待重试');
    case 'CANCELLED':
      return t('platform.directory-job.cancelled', '已取消');
    default:
      return String(props.record.status ?? '—');
  }
});
const metrics = computed(() => [
  { key: 'accountsCreated', label: t('platform.directory-job.created', '新增账号') },
  { key: 'accountsReused', label: t('platform.directory-job.reused', '复用账号') },
  { key: 'people', label: t('platform.directory-job.people', '扫描人员') },
]);
const diagnostics = computed(() => [
  { key: 'conflicts', label: t('platform.directory-job.conflicts', '账号或任职冲突'), pages: false },
  { key: 'unknownStatus', label: t('platform.federation.unknown-status', '来源状态未知'), pages: false },
  { key: 'failedPages', label: t('platform.directory-job.failed-pages', '读取或处理失败页'), pages: true },
]);

function amount(key: string, pages = false) {
  const value = statistic(stats.value?.[key]);
  if (value === undefined) return '—';
  return pages
    ? t('platform.directory-job.page-count', '{count} 页', { count: format.value.format(value) })
    : t('platform.directory-job.person-count', '{count} 人', { count: format.value.format(value) });
}
</script>

<template>
  <article class="directory-job">
    <header>
      <h2>{{ t('platform.directory-job.outcome', '开户结果') }}</h2>
      <span class="status" :data-state="record.status">{{ status }}</span>
    </header>
    <dl class="metrics">
      <div v-for="metric in metrics" :key="metric.key">
        <dt>{{ metric.label }}</dt>
        <dd>{{ amount(metric.key) }}</dd>
      </div>
    </dl>
    <section :aria-labelledby="diagnosticHeading">
      <h3 :id="diagnosticHeading">{{ t('platform.directory-job.diagnostics', '异常统计') }}</h3>
      <dl class="diagnostics">
        <div v-for="item in diagnostics" :key="item.key">
          <dt>{{ item.label }}</dt>
          <dd>{{ amount(item.key, item.pages) }}</dd>
        </div>
      </dl>
    </section>
    <details>
      <summary>{{ t('platform.directory-job.details', '运行详情') }}</summary>
      <div class="technical"><slot /></div>
    </details>
  </article>
</template>

<style scoped>
.directory-job {
  display: grid;
  gap: 18px;
  padding: 16px;
}
header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
h2,
h3,
dl,
dd {
  margin: 0;
}
h2 {
  font-size: 17px;
}
h3 {
  font-size: 14px;
  margin-bottom: 8px;
}
.status {
  padding: 3px 8px;
  border-radius: 5px;
  background: var(--muyun-surface-muted);
  font-size: 13px;
}
.status[data-state='SUCCEEDED'] {
  color: var(--muyun-success-text);
  background: var(--muyun-success-bg);
}
.status[data-state='FAILED'] {
  color: var(--muyun-danger-text);
  background: var(--muyun-danger-bg);
}
.metrics,
.diagnostics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.metrics div {
  padding: 9px;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
}
.metrics div:first-child {
  border-color: color-mix(in srgb, var(--muyun-primary) 24%, var(--muyun-border));
  background: color-mix(in srgb, var(--muyun-primary) 5%, var(--muyun-surface));
}
dt {
  color: var(--muyun-text-muted);
  font-size: 12px;
}
dd {
  font-variant-numeric: tabular-nums;
}
.metrics dd {
  font-size: clamp(17px, 3vw, 25px);
  font-weight: 650;
}
.diagnostics {
  padding: 9px;
  border: 1px solid var(--muyun-border-subtle);
  border-radius: 6px;
}
.diagnostics dd {
  font-size: 15px;
  font-weight: 600;
}
details {
  border-top: 1px solid var(--muyun-border-subtle);
  padding-top: 10px;
}
summary {
  cursor: pointer;
  font-weight: 600;
}
.technical {
  padding-top: 8px;
}
</style>
