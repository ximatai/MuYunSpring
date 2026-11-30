<script setup lang="ts">
import { Popover as APopover } from 'ant-design-vue';

defineOptions({ name: 'UiPopover', inheritAttrs: false });
const open = defineModel<boolean>('open');

const props = withDefaults(
  defineProps<{
    trigger?: 'click' | 'hover' | 'focus';
    /** Hide the popup and ignore dismissal while a blocking overlay owns interaction. */
    suspended?: boolean;
    /** Let content supply the visible surfaces within the anchored popup. */
    bare?: boolean;
    placement?:
      | 'top'
      | 'topLeft'
      | 'topRight'
      | 'right'
      | 'rightTop'
      | 'rightBottom'
      | 'bottom'
      | 'bottomLeft'
      | 'bottomRight'
      | 'left'
      | 'leftTop'
      | 'leftBottom';
  }>(),
  { trigger: 'click', placement: 'bottom', suspended: false },
);

function updateOpen(next: boolean) {
  if (!props.suspended) open.value = next;
}
</script>

<template>
  <APopover
    :open="open"
    :arrow="bare ? false : undefined"
    :trigger="trigger"
    :placement="placement"
    :class="$attrs.class"
    :style="$attrs.style"
    :overlay-style="suspended ? { visibility: 'hidden' } : undefined"
    :overlay-inner-style="bare ? { padding: 0, background: 'transparent', boxShadow: 'none' } : undefined"
    @open-change="updateOpen"
  >
    <slot />
    <template #content><slot name="content" /></template>
  </APopover>
</template>
