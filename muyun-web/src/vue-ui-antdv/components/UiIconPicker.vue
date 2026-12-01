<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import UiButton from './UiButton.vue';
import UiIcon, { type UiIconName } from './UiIcon.vue';
import UiInput from './UiInput.vue';
import type { UiIconOption } from '../types';

defineOptions({ name: 'UiIconPicker', inheritAttrs: false });

const value = defineModel<UiIconName | null>({ required: true });
const props = defineProps<{
  label: string;
  options: readonly UiIconOption[];
  /** Optional choice that stores null, with a glyph when null inherits an icon. */
  defaultOption?: { name?: UiIconName; label: string };
  disabled?: boolean;
  readonly?: boolean;
}>();

const language = useLanguageContext();
const searchLabel = computed(() => language.t('platform.ui.icon-picker.search', '搜索图标'));
const currentLabel = computed(() =>
  value.value == null
    ? (props.defaultOption?.label ?? language.t('platform.ui.icon-picker.unset', '选择图标'))
    : (props.options.find(({ name }) => name === value.value)?.label ?? value.value),
);
const currentIcon = computed(() => value.value ?? props.defaultOption?.name);
const open = ref(false);
const locked = computed(() => props.disabled || props.readonly);
watch(locked, (locked) => {
  if (locked) open.value = false;
});
const search = ref('');
const panelId = useId();
const root = ref<HTMLElement>();
const visible = computed(() => {
  const query = search.value.trim().toLocaleLowerCase(language.languageTag.value);
  return props.options.filter(
    ({ label, name }) =>
      label.toLocaleLowerCase(language.languageTag.value).includes(query) || name.includes(query),
  );
});

function close() {
  open.value = false;
  root.value?.querySelector('button')?.focus();
}

function toggle() {
  if (locked.value) return;
  if (open.value) {
    close();
  } else {
    search.value = '';
    open.value = true;
  }
}

function choose(icon: UiIconName | null) {
  if (locked.value) return;
  value.value = icon;
  close();
}

function escape(event: KeyboardEvent) {
  if (!open.value) return;
  event.preventDefault();
  event.stopPropagation();
  close();
}
</script>

<template>
  <div ref="root" class="ui-icon-picker" @keydown.esc="escape">
    <UiButton
      class="ui-icon-picker__trigger"
      :aria-label="`${label} · ${currentLabel}`"
      :disabled="disabled"
      :aria-disabled="readonly || undefined"
      :aria-expanded="open"
      :aria-controls="open ? panelId : undefined"
      @click="toggle"
    >
      <span v-if="currentIcon" class="ui-icon-picker__current" aria-hidden="true">
        <UiIcon :name="currentIcon" />
      </span>
      <span class="ui-icon-picker__label">{{ currentLabel }}</span>
      <span class="ui-icon-picker__chevron" aria-hidden="true">
        <UiIcon :name="open ? 'up' : 'down'" />
      </span>
    </UiButton>
    <div v-if="open" :id="panelId" class="ui-icon-picker__panel" role="group" :aria-label="label">
      <UiInput
        v-model:value="search"
        :aria-label="searchLabel"
        :placeholder="searchLabel"
        autofocus
        allow-clear
      />
      <div v-if="visible.length" class="ui-icon-picker__grid">
        <UiButton
          v-for="option in visible"
          :key="option.name"
          class="ui-icon-picker__tile"
          :aria-label="option.label"
          :title="option.label"
          :aria-pressed="value === option.name"
          :selected="value === option.name"
          @click="choose(option.name)"
        >
          <UiIcon :name="option.name" />
          <UiIcon v-if="value === option.name" name="check" class="ui-icon-picker__mark" />
        </UiButton>
      </div>
      <p v-else class="ui-icon-picker__empty" role="status">
        {{ language.t('platform.ui.icon-picker.empty', '没有匹配的图标') }}
      </p>
      <UiButton
        v-if="defaultOption"
        class="ui-icon-picker__default"
        :aria-label="defaultOption.label"
        :aria-pressed="value == null"
        :selected="value == null"
        @click="choose(null)"
      >
        <span v-if="defaultOption.name" class="ui-icon-picker__default-icon" aria-hidden="true">
          <UiIcon :name="defaultOption.name" />
        </span>
        {{ defaultOption.label }}
      </UiButton>
    </div>
  </div>
</template>

<style scoped>
.ui-icon-picker {
  display: grid;
  gap: 6px;
  min-width: 0;
}

.ui-icon-picker__trigger.ant-btn {
  display: flex;
  align-items: center;
  gap: 8px;
  justify-content: flex-start;
  width: 100%;
  height: 36px;
  padding-inline: 6px 10px;
  text-align: start;
}

.ui-icon-picker__current,
.ui-icon-picker__default-icon {
  display: inline-grid;
  flex: none;
  place-items: center;
  width: 24px;
  height: 24px;
  font-size: 17px;
}

.ui-icon-picker__current {
  border-radius: var(--muyun-radius-control, 4px);
  color: var(--muyun-primary);
  background: var(--muyun-selected);
}

.ui-icon-picker__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ui-icon-picker__chevron {
  flex: none;
  margin-inline-start: auto;
  color: var(--muyun-text-muted);
  font-size: 11px;
}

.ui-icon-picker__panel {
  display: grid;
  gap: 9px;
  padding: 8px;
  border: 1px solid var(--muyun-border);
  border-radius: var(--muyun-radius-control, 4px);
  background: var(--muyun-surface);
}

.ui-icon-picker__grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 6px;
}

.ui-icon-picker__tile.ant-btn {
  position: relative;
  display: grid;
  place-items: center;
  min-width: 0;
  height: 38px;
  padding: 0;
  font-size: 18px;
}

.ui-icon-picker__tile.ant-btn[aria-pressed='true'] {
  border-color: var(--muyun-primary);
}

.ui-icon-picker__mark {
  position: absolute;
  inset-block-start: 3px;
  inset-inline-end: 3px;
  font-size: 9px;
}

.ui-icon-picker__default.ant-btn {
  display: flex;
  align-items: center;
  justify-content: flex-start;
  gap: 6px;
  min-height: 34px;
  padding-inline: 6px;
  font-size: 13px;
}

.ui-icon-picker__empty {
  margin: 4px;
  color: var(--muyun-text-secondary);
  font-size: 13px;
}
</style>
