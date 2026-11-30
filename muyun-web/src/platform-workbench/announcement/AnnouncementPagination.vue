<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { UiButton } from '@muyun/vue-ui-antdv';

const language = useLanguageContext();
defineProps<{ page: number; pages: number; loading?: boolean }>();
const emit = defineEmits<{ 'update:page': [page: number] }>();
</script>

<template>
  <div v-if="pages > 1" class="announcement-pagination">
    <UiButton
      size="small"
      icon-name="left"
      :disabled="loading || page <= 1"
      :aria-label="language.t('platform.announcement.previous-page', '上一页')"
      @click="emit('update:page', page - 1)"
    />
    <span aria-live="polite">{{ page }} / {{ pages }}</span>
    <UiButton
      size="small"
      icon-name="right"
      :disabled="loading || page >= pages"
      :aria-label="language.t('platform.announcement.next-page', '下一页')"
      @click="emit('update:page', page + 1)"
    />
  </div>
</template>

<style scoped>
.announcement-pagination {
  display: flex;
  align-items: center;
  gap: 10px;
  justify-content: flex-end;
  margin-top: 8px;
}
</style>
