<script setup lang="ts">
import { UiButton, UiSelect } from '@muyun/vue-ui-antdv';
import { useLanguageContext } from '@muyun/web-core';
import type { CreateOrganizationState } from './createOrganization';

defineProps<{ state: CreateOrganizationState; disabled?: boolean }>();
defineEmits<{ select: [id: string]; retry: [] }>();
const language = useLanguageContext();
</script>

<template>
  <div class="create-organization">
    <span
      ><span v-if="state.options.length > 1" aria-hidden="true" class="required">* </span
      >{{ language.t('platform.record.organization', '归属机构') }}</span
    >
    <span v-if="state.status === 'loading'" role="status">{{
      language.t('platform.record.organization-loading', '正在加载可选机构…')
    }}</span>
    <template v-else-if="state.status === 'failed' || !state.options.length">
      <span role="alert">{{
        state.status === 'failed'
          ? language.t('platform.record.organization-failed', '无法加载归属机构')
          : language.t('platform.record.organization-empty', '当前没有可用于新增的机构')
      }}</span>
      <UiButton :disabled="disabled" @click="$emit('retry')">{{
        language.t('platform.record.organization-retry', '重新加载')
      }}</UiButton>
    </template>
    <strong v-else-if="state.options.length === 1">{{ state.options[0].label }}</strong>
    <UiSelect
      v-else
      show-search
      aria-required="true"
      :disabled="disabled"
      :options="state.options"
      :value="state.selected"
      :aria-label="language.t('platform.record.organization', '归属机构')"
      :placeholder="language.t('platform.record.organization-select', '请选择归属机构')"
      @update:value="$emit('select', String($event))"
    />
    <small v-if="state.options.length">{{
      language.t('platform.record.organization-lock', '保存后不能通过普通编辑更改归属机构。')
    }}</small>
  </div>
</template>

<style scoped>
.create-organization {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 16px;
}
.required {
  color: var(--muyun-danger-text);
}
small {
  color: var(--muyun-text-muted);
}
.create-organization > :nth-child(2) {
  min-width: min(100%, 220px);
  max-width: 100%;
}
</style>
