<script setup lang="ts">
import { computed, ref } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import {
  UiButton,
  UiDataTable,
  UiIcon,
  UiInput,
  UiSwitch,
  type UiDataTableColumn,
} from '@muyun/vue-ui-antdv';

defineProps<{ scenario: 'workbench' | 'list' | 'form' }>();

const language = useLanguageContext();
const createLabel = computed(() => t('preview-create', '新建记录'));
const enabled = ref(true);
const recordTitle = ref('');
const rows = [
  { id: 'R-102', status: 'positive' },
  { id: 'R-101', status: 'warning' },
  { id: 'R-100', status: 'danger' },
];
const columns = computed<UiDataTableColumn[]>(() => [
  { key: 'id', title: t('preview-id', '编号') },
  { key: 'status', title: t('preview-status', '业务状态') },
]);
const statuses = computed<Record<string, string>>(() => ({
  positive: t('preview-success', '已完成'),
  warning: t('preview-warning', '警告'),
  danger: t('preview-danger', '危险'),
}));
function t(key: string, fallback: string) {
  return language.t(`platform.workbench-theme.${key}`, fallback);
}
</script>

<template>
  <section v-if="scenario === 'workbench'" class="theme-preview">
    <header class="preview-brand">
      <span class="preview-logo"><UiIcon name="app" /></span><strong>MuYun</strong>
    </header>
    <div class="preview-workbench">
      <div class="preview-navigation">
        <span class="selected">{{ t('preview-records', '记录管理') }}</span>
        <span>{{ t('preview-overview', '概览') }}</span>
      </div>
      <div class="preview-main">
        <div class="preview-tabs">
          <span>{{ t('preview-records', '记录管理') }}</span>
        </div>
        <div class="preview-content">
          <div class="preview-row">
            <strong>{{ t('preview-record-list', '记录列表') }}</strong>
            <UiButton type="primary" size="small" icon-name="plus">{{ createLabel }}</UiButton>
          </div>
          <div class="preview-row selected">
            <span>{{ t('preview-selection', '当前选中') }}</span>
            <UiSwitch v-model:checked="enabled" size="small" :aria-label="t('preview-switch', '示例开关')" />
          </div>
        </div>
      </div>
    </div>
  </section>

  <section v-else-if="scenario === 'list'" class="theme-preview preview-canvas">
    <div class="preview-content">
      <div class="preview-row">
        <strong>{{ t('preview-record-list', '记录列表') }}</strong>
        <UiButton type="primary" size="small" icon-name="plus">{{ createLabel }}</UiButton>
      </div>
      <UiDataTable :rows="rows" :columns="columns" selected-row-key="R-102" size="small">
        <template #cell="{ column, value }">
          <span v-if="column.key === 'status'" :class="['preview-state', String(value)]">{{
            statuses[String(value)]
          }}</span>
          <span v-else>{{ value }}</span>
        </template>
      </UiDataTable>
    </div>
  </section>

  <section v-else class="theme-preview preview-form">
    <div class="preview-modal">
      <strong>{{ createLabel }}</strong>
      <label>
        <span>{{ t('preview-record-title', '记录名称') }}</span>
        <UiInput
          v-model:value="recordTitle"
          :aria-label="t('preview-record-title', '记录名称')"
          :placeholder="t('preview-enter-title', '输入记录名称')"
        />
      </label>
      <div class="preview-modal-actions">
        <UiButton size="small">{{ language.t('platform.action.cancel', '取消') }}</UiButton>
        <UiButton type="primary" size="small">{{ language.t('platform.action.save', '保存') }}</UiButton>
      </div>
    </div>
  </section>
</template>

<style scoped>
.theme-preview {
  overflow: hidden;
  min-width: 0;
  border: 1px solid var(--muyun-support-border);
  border-radius: 6px;
  background: var(--muyun-support-surface);
  color: var(--muyun-support-text);
}
.preview-brand {
  display: flex;
  align-items: center;
  padding: 10px 12px;
  gap: 8px;
  border-bottom: 1px solid var(--muyun-support-border);
}
.preview-logo {
  display: grid;
  width: 24px;
  height: 24px;
  place-items: center;
  border-radius: 4px;
  background: var(--muyun-theme-base);
  color: var(--muyun-theme-on-base);
}
.preview-workbench {
  display: grid;
  grid-template-columns: max-content minmax(0, 1fr);
}
.preview-navigation {
  display: grid;
  align-content: start;
  gap: 4px;
  padding: 8px;
  border-inline-end: 1px solid var(--muyun-support-border);
  color: var(--muyun-support-text-body);
}
.preview-navigation span,
.selected {
  padding: 4px 8px;
  border-radius: 4px;
}
.selected {
  color: var(--muyun-theme-soft-text);
  background: var(--muyun-theme-soft);
}
.preview-main,
.preview-canvas {
  min-width: 0;
  background: var(--muyun-support-canvas);
}
.preview-tabs {
  display: flex;
  padding: 7px 8px 0;
  border-bottom: 1px solid var(--muyun-support-border);
}
.preview-tabs span {
  padding: 3px 8px;
  border: 1px solid var(--muyun-support-border);
  border-top: 2px solid var(--muyun-brand-accent-base);
  border-bottom: 0;
  border-radius: 4px 4px 0 0;
  background: var(--muyun-support-surface);
  color: var(--muyun-theme-base);
}
.preview-content {
  margin: 8px;
  padding: 8px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 4px;
  background: var(--muyun-support-surface);
}
.preview-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 8px;
  margin-bottom: 6px;
}
.preview-row:last-child {
  margin: 0;
}
.preview-state {
  padding: 2px 6px;
  border-radius: 4px;
}
.positive {
  background: var(--muyun-positive-soft);
  color: var(--muyun-positive-soft-text);
}
.warning {
  background: var(--muyun-warning-soft);
  color: var(--muyun-warning-soft-text);
}
.danger {
  background: var(--muyun-danger-soft);
  color: var(--muyun-danger-soft-text);
}
.preview-form {
  padding: 12px;
  background: var(--muyun-support-canvas);
}
.preview-modal {
  display: grid;
  gap: 10px;
  max-width: 340px;
  margin-inline: auto;
  padding: 12px;
  border: 1px solid var(--muyun-support-border);
  border-radius: 6px;
  background: var(--muyun-support-elevated);
}
.preview-modal label {
  display: grid;
  gap: 4px;
  color: var(--muyun-support-text-body);
}
.preview-modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 6px;
}
</style>
