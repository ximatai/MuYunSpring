<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import type { MenuRecord } from '@muyun/web-contracts';
import { useLanguageContext, type HttpClient } from '@muyun/web-core';
import {
  ReferencePicker,
  createListRecordPickerProvider,
  type ReferencePickerProvider,
} from '@muyun/platform-components';
import { UiSpin } from '@muyun/vue-ui-antdv';

const props = defineProps<{ menu: MenuRecord; http: HttpClient; value?: string }>();
const emit = defineEmits<{ 'update:value': [value: string | undefined] }>();
const language = useLanguageContext();
const provider = shallowRef<ReferencePickerProvider>();
const ready = ref(false);
let active = true;
onBeforeUnmount(() => {
  active = false;
});
async function load() {
  try {
    const source = await createListRecordPickerProvider(props.http, props.menu, language, () => active);
    if (active) provider.value = source;
  } catch {
    // An unavailable list must not trigger an unscoped fallback read.
  } finally {
    if (active) ready.value = true;
  }
}
void load();
</script>
<template>
  <UiSpin v-if="!ready" />
  <ReferencePicker
    v-else-if="provider"
    mode="dropdown"
    :value="value || undefined"
    :provider="provider"
    :dropdown-search-delay="230"
    :title="language.t('platform.role.find-record', '搜索记录')"
    :columns="[
      { key: 'title', title: language.t('platform.reference-picker.name', '名称') },
      { key: 'id', title: language.t('platform.role.manual-id', '记录 ID') },
    ]"
    :placeholder="language.t('platform.role.search-visible-records', '搜索你可查看的记录')"
    @update:value="emit('update:value', Array.isArray($event) ? $event[0] : $event)"
  />
  <span v-else role="alert">{{
    language.t('platform.role.record-search-unavailable', '无法搜索此列表，请使用详情链接或记录 ID。')
  }}</span>
</template>
