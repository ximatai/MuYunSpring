<script setup lang="ts">
import { useLanguageContext, useModuleContext } from '@muyun/web-core';
import { RecordPicker, type RecordPickerRecord } from '@muyun/platform-components';
defineProps<{ value?: string; disabled?: boolean }>();
const emit = defineEmits<{ 'update:value': [value: string | undefined] }>();
const context = useModuleContext<RecordPickerRecord>({
  moduleAlias: 'iam.tenant',
  runtimeAccess: 'REFERENCE',
});
const language = useLanguageContext();
</script>

<template>
  <RecordPicker
    :context="context"
    mode="list"
    :value="value"
    :disabled="disabled"
    :placeholder="language.t('platform.role.select-tenant', '选择目标租户')"
    @update:value="emit('update:value', $event)"
  />
</template>
