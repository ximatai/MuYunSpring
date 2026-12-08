<script setup lang="ts">
import { useLanguageContext } from '@muyun/web-core';
import { Modal as AModal } from 'ant-design-vue';
import { computed, ref } from 'vue';
import { useUiBlockingOverlayVisibility } from '../blockingOverlays';

const language = useLanguageContext();

defineOptions({ name: 'UiModal', inheritAttrs: false });
defineSlots<{ default?: () => unknown; operation?: () => unknown }>();

const props = withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    confirmText?: string;
    cancelText?: string;
    confirmLoading?: boolean;
    confirmDisabled?: boolean;
    closable?: boolean;
    /** Keeps dialog actions reachable while long content scrolls within the viewport. */
    scrollContent?: boolean;
    width?: number | string;
  }>(),
  {
    confirmText: undefined,
    cancelText: undefined,
    confirmLoading: false,
    confirmDisabled: false,
    closable: true,
    scrollContent: false,
    width: 420,
  },
);

const resolvedConfirmText = computed(
  () => props.confirmText ?? language.t('platform.screen.UiModal.confirmText', '确认'),
);
const resolvedCancelText = computed(() => props.cancelText ?? language.t('platform.action.cancel', '取消'));
const confirmButton = computed(() => ({ disabled: props.confirmDisabled, class: 'ui-button--theme-solid' }));

const overlayContent = ref<HTMLElement>();
const updateOverlayVisibility = useUiBlockingOverlayVisibility(() => props.open, overlayContent);

const emit = defineEmits<{
  confirm: [];
  cancel: [];
}>();
</script>

<template>
  <AModal
    :open="open"
    :title="title"
    :ok-text="resolvedConfirmText"
    :cancel-text="resolvedCancelText"
    :confirm-loading="confirmLoading"
    :ok-button-props="confirmButton"
    :closable="closable"
    :mask-closable="false"
    :keyboard="closable"
    :width="width"
    :class="$attrs.class"
    :style="$attrs.style"
    @ok="emit('confirm')"
    @cancel="emit('cancel')"
    @after-close="updateOverlayVisibility(false)"
  >
    <div ref="overlayContent" :class="{ 'ui-modal-scroll-content': scrollContent }"><slot /></div>
    <template v-if="$slots.operation" #footer><slot name="operation" /></template>
  </AModal>
</template>

<style scoped>
.ui-modal-scroll-content {
  max-height: calc(100dvh - 260px);
  overflow-y: auto;
  overflow-x: hidden;
  padding-inline: 3px;
}
</style>
