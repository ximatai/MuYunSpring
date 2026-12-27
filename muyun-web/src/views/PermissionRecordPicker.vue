<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef } from 'vue';
import type { MenuRecord } from '@muyun/web-contracts';
import { useLanguageContext, type HttpClient } from '@muyun/web-core';
import {
  ReferencePicker,
  createListRecordPickerProvider,
  type ListRecordPickerProvider,
  type ListRecordSelection,
} from '@muyun/platform-components';
import { UiSpin } from '@muyun/vue-ui-antdv';

const props = defineProps<{ menu: MenuRecord; http: HttpClient; selection?: ListRecordSelection }>();
const emit = defineEmits<{ select: [selection?: ListRecordSelection] }>();
const missing = ref(false);
function select(value: unknown) {
  missing.value = false;
  emit('select', typeof value === 'string' ? provider.value?.selectionOf(value) : undefined);
}
const language = useLanguageContext();
const provider = shallowRef<ListRecordPickerProvider>();
const ready = ref(false);
let active = true;
onBeforeUnmount(() => {
  active = false;
});
async function load() {
  try {
    const source = await createListRecordPickerProvider(props.http, props.menu, language, () => active);
    if (!source || !active) return;
    const previous = props.selection;
    if (previous) {
      // A module need not publish ID as a filter. Recheck the original result page and exact ID.
      // A display placeholder or an unsuccessful read cannot authorize a replay.
      const page = await source.searchPage(previous.page).catch(() => undefined);
      if (!active) return;
      const restored = page?.records.some((row) => row.id === previous.id)
        ? source.selectionOf(previous.id)
        : undefined;
      missing.value = !restored;
      emit('select', restored);
    }
    provider.value = source;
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
    :value="selection?.id"
    :provider="provider"
    :dropdown-search-delay="230"
    :title="language.t('platform.role.find-record', '搜索记录')"
    :columns="[
      { key: 'title', title: language.t('platform.reference-picker.name', '名称') },
      { key: 'id', title: language.t('platform.role.manual-id', '记录 ID') },
    ]"
    :placeholder="
      missing
        ? language.t('platform.role.record-reselect', '未能确认原记录，请重新选择')
        : language.t('platform.role.search-visible-records', '搜索你可查看的记录')
    "
    @update:value="select(Array.isArray($event) ? $event[0] : $event)"
  />
  <span v-else role="alert">{{
    language.t('platform.role.record-search-unavailable', '无法搜索此列表，请使用详情链接或记录 ID。')
  }}</span>
</template>
