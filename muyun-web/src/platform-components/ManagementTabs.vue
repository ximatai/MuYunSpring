<script setup lang="ts">
import { computed, ref } from 'vue';
import { useLanguageContext } from '@muyun/web-core';

const language = useLanguageContext();
defineOptions({ name: 'ManagementTabs' });

const props = withDefaults(
  defineProps<{
    tabs: Array<{ key: string; title: string }>;
    activeKey?: string;
    disabled?: boolean;
    label?: string;
    appearance?: 'section' | 'header';
  }>(),
  { activeKey: undefined, label: undefined, appearance: 'section' },
);

const resolvedLabel = computed(
  () => props.label ?? language.t('platform.screen.ManagementTabs.label', '视图切换'),
);

const emit = defineEmits<{
  'update:activeKey': [key: string];
}>();
const focusedKey = ref<string>();
const entryKey = computed(
  () =>
    props.tabs.find((tab) => tab.key === focusedKey.value)?.key ??
    props.tabs.find((tab) => tab.key === props.activeKey)?.key ??
    props.tabs[0]?.key,
);

// Focus moves independently of activation. A tab switch may require discarding edits.
function moveFocus(event: KeyboardEvent) {
  if (props.disabled || event.altKey || event.ctrlKey || event.metaKey) return;
  const list = event.currentTarget as HTMLElement;
  const tabs = Array.from(list.querySelectorAll<HTMLButtonElement>('[role="tab"]'));
  const index = tabs.indexOf(event.target as HTMLButtonElement);
  if (index < 0) return;
  const step = getComputedStyle(list).direction === 'rtl' ? -1 : 1;
  let next: number;
  switch (event.key) {
    case 'Home':
      next = 0;
      break;
    case 'End':
      next = tabs.length - 1;
      break;
    case 'ArrowRight':
      next = index + step;
      break;
    case 'ArrowLeft':
      next = index - step;
      break;
    default:
      return;
  }
  event.preventDefault();
  tabs[(next + tabs.length) % tabs.length]?.focus();
}
</script>

<template>
  <nav
    v-if="tabs.length > 1"
    class="management-tabs"
    :class="{ 'management-tabs--header': appearance === 'header' }"
    role="tablist"
    :aria-label="resolvedLabel"
    @keydown="moveFocus"
  >
    <button
      v-for="tab in tabs"
      :key="tab.key"
      class="management-tabs__tab"
      :class="{ 'management-tabs__tab--active': tab.key === activeKey }"
      :disabled="disabled"
      type="button"
      role="tab"
      :tabindex="tab.key === entryKey ? 0 : -1"
      :aria-selected="tab.key === activeKey"
      @focus="focusedKey = tab.key"
      @blur="focusedKey = undefined"
      @click="emit('update:activeKey', tab.key)"
    >
      {{ tab.title }}
    </button>
  </nav>
</template>

<style scoped>
.management-tabs {
  display: flex;
  gap: 0 16px;
  flex-wrap: wrap;
  min-height: 34px;
  border-bottom: 1px solid var(--muyun-border);
}

.management-tabs__tab {
  position: relative;
  padding: 8px 0;
  overflow-wrap: anywhere;
  border: 0;
  color: var(--muyun-text-secondary);
  background: transparent;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}

.management-tabs__tab::after {
  position: absolute;
  right: 0;
  bottom: -1px;
  left: 0;
  height: 2px;
  background: transparent;
  content: '';
}

.management-tabs__tab:not(:disabled):hover,
.management-tabs__tab:focus-visible {
  color: var(--muyun-primary);
}
.management-tabs__tab:focus-visible {
  outline: 2px solid var(--muyun-primary);
  outline-offset: -2px;
}
.management-tabs__tab--active {
  color: var(--muyun-primary);
  font-weight: 600;
}

.management-tabs__tab--active::after {
  background: currentColor;
}

.management-tabs__tab:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}
.management-tabs--header {
  min-height: var(--muyun-management-panel-header-height, 30px);
  border-bottom: 0;
  flex-wrap: nowrap;
}
.management-tabs--header .management-tabs__tab {
  padding: 4px 0;
  font-size: 14px;
  white-space: nowrap;
}
</style>
