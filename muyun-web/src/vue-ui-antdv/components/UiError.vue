<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { Alert as AAlert } from 'ant-design-vue';

const language = useLanguageContext();

defineOptions({ name: 'UiError', inheritAttrs: false });

defineProps<{
  id?: string;
  title?: string;
  message: string;
  /** A single field-level message without a panel title. */
  inline?: boolean;
}>();
</script>

<template>
  <span
    v-if="inline"
    :id="id"
    role="alert"
    class="ui-error-inline"
    :class="$attrs.class"
    :style="$attrs.style"
    >{{ message }}</span
  >
  <AAlert
    v-else
    :id="id"
    type="error"
    show-icon
    :message="title ?? language.t('platform.screen.UiError.could-not-load', '加载失败')"
    :description="message"
    :class="$attrs.class"
    :style="$attrs.style"
  />
</template>

<style scoped>
.ui-error-inline {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
  font-size: 13px;
  line-height: 1.6;
}
</style>
