<script setup lang="ts">
import { computed, h } from 'vue';
import { richTextFormat, richTextExtendedFormat } from '@muyun/web-contracts';
import { parseRichText, readRichText } from './richTextDocument';
import RichTextImage from './RichTextImage.vue';
import type { RichTextImageReader } from './richTextImageTransfer';

const props = defineProps<{ body: string; bodyFormat?: string | null; readImage?: RichTextImageReader }>();
const renderContent = computed(() => {
  const document =
    props.bodyFormat === richTextFormat || props.bodyFormat === richTextExtendedFormat
      ? parseRichText(props.body, props.bodyFormat === richTextExtendedFormat)
      : undefined;
  if (!document) return () => h('p', props.body);
  const reader = props.readImage;
  return () => h('div', [readRichText(document, (fileId) => h(RichTextImage, { fileId, reader }))]);
});
</script>
<template><component :is="renderContent" class="rich-text-content" /></template>
<style scoped>
.rich-text-content {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  margin: 0;
}
.rich-text-content :deep(p) {
  margin: 0;
}
.rich-text-content :deep(blockquote) {
  margin: 0.5em 0;
  border-inline-start: 3px solid var(--muyun-border);
  padding-inline-start: 0.8em;
}
.rich-text-content :deep(h2),
.rich-text-content :deep(h3) {
  margin: 0.5em 0 0.2em;
  font-weight: 600;
  line-height: 1.35;
}
.rich-text-content :deep(h2) {
  font-size: 1.3em;
}
.rich-text-content :deep(h3) {
  font-size: 1.15em;
}
.rich-text-content :deep(p + p) {
  margin-top: 0.4em;
}
.rich-text-content :deep(ul),
.rich-text-content :deep(ol) {
  margin-block: 0.3em;
  padding-inline-start: 1.5em;
}
</style>
