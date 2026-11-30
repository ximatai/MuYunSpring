<script setup lang="ts">
import { computed } from 'vue';
import { formatPlatformDateTime, useLanguageContext, usePlatformTimeZoneContext } from '@muyun/web-core';

const props = withDefaults(defineProps<{ value: string; timeZone?: string }>(), { timeZone: undefined });
const language = useLanguageContext();
const accountTimeZone = usePlatformTimeZoneContext();
const display = computed(() =>
  formatPlatformDateTime(props.value, {
    language,
    timeZone: props.timeZone ?? accountTimeZone?.value,
    precision: 'minute',
  }),
);
</script>

<template>
  <time v-if="display.valid" :datetime="display.datetime" :title="display.title">{{ display.text }}</time>
</template>

<style scoped>
time {
  font-variant-numeric: tabular-nums;
}
</style>
