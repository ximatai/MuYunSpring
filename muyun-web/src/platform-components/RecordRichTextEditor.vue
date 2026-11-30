<script setup lang="ts">
import { computed, watch } from 'vue';
import type { ModuleContext } from '@muyun/web-core';
import RichTextEditor from './asyncRichTextEditor';
import { fileReferenceDraftRecordId } from './fileReferenceTransfer';
import { recordRichTextReader } from './recordRichTextImages';
import { readRichTextImage, uploadRichTextImage, type RichTextImageTransfer } from './richTextImageTransfer';

const props = defineProps<{
  value: string;
  label: string;
  disabled?: boolean;
  required?: boolean;
  invalid?: boolean;
  placeholder?: string;
  record: Record<string, unknown>;
  fieldName: string;
  sessionKey?: string | number;
  context?: ModuleContext<unknown>;
  creating: boolean;
}>();

const emit = defineEmits<{
  'update:value': [value: string];
  'update:record-id': [id: string];
  'images-unsettled': [unsettled: boolean];
}>();

const key = computed(() =>
  JSON.stringify([
    props.context?.moduleAlias,
    props.fieldName,
    props.sessionKey,
    props.creating ? 'create' : props.record.id,
  ]),
);
const pending = new Map<string, string>();
watch(key, () => pending.clear(), { flush: 'sync' });

const transfer = computed<RichTextImageTransfer | undefined>(() => {
  const context = props.context;
  if (context?.runtime.snapshot()?.moduleKind !== 'dynamic') return;
  const { http, moduleAlias } = context;
  const segment = encodeURIComponent;
  const base = `/${segment(moduleAlias)}`;
  const field = segment(props.fieldName);
  const session = key.value;
  const pendingPath = props.creating
    ? (id: string) => `${base}/rich-text-images/drafts/${segment(id)}/${field}`
    : (id: string) => `${base}/update/${segment(id)}/rich-text-images/${field}`;
  return {
    key: session,
    async upload(file, signal) {
      const id = fileReferenceDraftRecordId(props.record);
      if (props.record.id !== id) emit('update:record-id', id);
      const fileId = await uploadRichTextImage(http, pendingPath(id), file, signal);
      if (session === key.value && !signal.aborted) pending.set(fileId, id);
      return fileId;
    },
    read(fileId, signal) {
      const draftId = pending.get(fileId);
      if (draftId) return readRichTextImage(http, `${pendingPath(draftId)}/${segment(fileId)}`, signal);
      const reader = recordRichTextReader(context, props.record.id, props.fieldName);
      return reader ? reader(fileId, signal) : Promise.reject(new Error('Missing image record'));
    },
  };
});
</script>

<template>
  <RichTextEditor
    :value="value"
    :label="label"
    :disabled="disabled"
    :required="required"
    :invalid="invalid"
    :placeholder="placeholder"
    :images="transfer"
    @update:value="emit('update:value', $event)"
    @images-unsettled="emit('images-unsettled', $event)"
  />
</template>
