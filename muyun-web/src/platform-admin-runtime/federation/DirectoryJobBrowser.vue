<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue';
import { useLanguageContext, type HttpClient } from '@muyun/web-core';
import { ModuleReferenceRecordDetailBrowser } from '@muyun/dynamic-page-runtime';
import { RecordDetailFields, ReferenceRecordDetailBrowser } from '@muyun/platform-components';
import { UiButton } from '@muyun/vue-ui-antdv';
import DirectoryJobOutcome from './DirectoryJobOutcome.vue';

defineProps<{ http: HttpClient; showRecordFields?: boolean; purpose?: 'sync' }>();
const { t } = useLanguageContext();
const moduleAlias = 'platform.job_run';
const detailed = ref<InstanceType<typeof ModuleReferenceRecordDetailBrowser>>();
const summary = ref<InstanceType<typeof ReferenceRecordDetailBrowser>>();
let disposed = false;

function openSummary(id: string) {
  if (!disposed) void summary.value?.browser.open(moduleAlias, id);
}
function openDetail(id: string) {
  if (!disposed) void detailed.value?.openRecord(moduleAlias, id);
}
async function showDetail(id: string) {
  await summary.value?.browser.close();
  openDetail(id);
}
function dispose() {
  if (disposed) return;
  disposed = true;
  summary.value?.browser.dispose();
  detailed.value?.browser.dispose();
}
onBeforeUnmount(dispose);
defineExpose({ openSummary, openDetail, dispose });
</script>

<template>
  <ModuleReferenceRecordDetailBrowser ref="detailed" :http="http" />
  <ReferenceRecordDetailBrowser ref="summary" :http="http">
    <template #detail="{ record, context }">
      <DirectoryJobOutcome :record="record" :purpose="purpose">
        <RecordDetailFields
          v-if="showRecordFields && summary"
          :record="record"
          :fields="summary.browser.fields.value"
          :option-context="context"
          :file-transfer-context="context"
        />
        <UiButton @click="showDetail(String(record.id))">
          {{ t('platform.directory-job.management', '打开作业管理详情') }}
        </UiButton>
      </DirectoryJobOutcome>
    </template>
  </ReferenceRecordDetailBrowser>
</template>
