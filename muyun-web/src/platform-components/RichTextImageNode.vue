<script setup lang="ts">
import { nodeViewProps, NodeViewWrapper } from '@tiptap/vue-3';
import { computed } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import RichTextImage from './RichTextImage.vue';
import type { RichTextImageReader } from './richTextImageTransfer';

const props = defineProps(nodeViewProps);
const language = useLanguageContext();
const uploadId = computed(() => props.node.attrs.uploadId as string | null);
const fileId = computed(() => props.node.attrs.fileId as string | null);
const reader = computed<RichTextImageReader | undefined>(() => props.extension.options.reader());
const uploading = computed(() => uploadId.value && props.extension.options.uploading(uploadId.value));
const canRetry = computed(() => uploadId.value && props.extension.options.canRetry(uploadId.value));
function retry() {
  if (uploadId.value) props.extension.options.retry(uploadId.value);
}
function remove() {
  if (props.editor.isEditable) props.deleteNode();
}
</script>

<template>
  <NodeViewWrapper as="span" class="rich-text-image-node" :class="{ selected }" contenteditable="false">
    <RichTextImage v-if="fileId" :file-id="fileId" :reader="reader" />
    <span v-else-if="uploading" role="status">
      {{ language.t('platform.rich-text.image-uploading', '正在上传图片…') }}
    </span>
    <span v-else-if="canRetry" role="status">
      {{ language.t('platform.rich-text.image-upload-failed', '图片上传失败') }}
    </span>
    <span v-else role="status">
      {{ language.t('platform.rich-text.image-reinsert', '请移除占位并重新插入图片') }}
    </span>
    <button
      v-if="!fileId && !uploading && canRetry && editor.isEditable"
      type="button"
      @mousedown.prevent
      @click="retry"
    >
      {{ language.t('platform.rich-text.retry-image', '重试') }}
    </button>
    <button
      v-if="editor.isEditable && (selected || !fileId)"
      type="button"
      @mousedown.prevent
      @click="remove"
    >
      {{ language.t('platform.rich-text.remove-image', '移除图片') }}
    </button>
  </NodeViewWrapper>
</template>

<style scoped>
.rich-text-image-node {
  display: inline-block;
  max-inline-size: 100%;
  vertical-align: middle;
}
.rich-text-image-node.selected {
  outline: 2px solid var(--muyun-primary);
}
.rich-text-image-node button {
  margin-inline-start: 0.4em;
}
</style>
