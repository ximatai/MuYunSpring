<script setup lang="ts">
import { computed, onScopeDispose, ref, watch } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { RichTextImageReader } from './richTextImageTransfer';

const props = defineProps<{ fileId: string; reader?: RichTextImageReader }>();
const language = useLanguageContext();
const label = computed(() => language.t('platform.rich-text.image', '图片'));
const host = ref<HTMLElement>();
const inView = ref(false);
const url = ref<string>();
const failed = ref(false);
let observer: IntersectionObserver | undefined;

watch(host, (element) => {
  observer?.disconnect();
  if (!element || inView.value) return;
  if (typeof IntersectionObserver === 'undefined') {
    inView.value = true;
    return;
  }
  observer = new IntersectionObserver((entries) => {
    if (!entries.some((entry) => entry.isIntersecting)) return;
    inView.value = true;
    observer?.disconnect();
  });
  observer.observe(element);
});

watch([inView, () => props.fileId, () => props.reader], async ([visible, fileId, reader], _, onCleanup) => {
  url.value = undefined;
  failed.value = false;
  if (!visible || !reader) return;
  const work = new AbortController();
  let objectUrl: string | undefined;
  onCleanup(() => {
    work.abort();
    if (objectUrl) URL.revokeObjectURL(objectUrl);
  });
  try {
    const image = await reader(fileId, work.signal);
    if (!work.signal.aborted) url.value = objectUrl = URL.createObjectURL(image);
  } catch {
    if (!work.signal.aborted) failed.value = true;
  }
});
onScopeDispose(() => observer?.disconnect());
</script>

<template>
  <span ref="host" class="rich-text-image">
    <img v-if="url && !failed" :src="url" :alt="label" draggable="false" @error="failed = true" />
    <span v-else>
      {{ failed ? language.t('platform.rich-text.image-unavailable', '图片暂不可用') : '[' + label + ']' }}
    </span>
  </span>
</template>

<style scoped>
.rich-text-image {
  display: inline-block;
  max-inline-size: 100%;
  vertical-align: middle;
}
.rich-text-image img {
  display: block;
  max-inline-size: 100%;
  max-block-size: 28rem;
  object-fit: contain;
}
</style>
