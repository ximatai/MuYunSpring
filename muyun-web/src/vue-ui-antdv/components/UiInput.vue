<script setup lang="ts">
import { Input as AInput } from 'ant-design-vue';
import { EyeOutlined, EyeInvisibleOutlined } from '@ant-design/icons-vue';
import { h } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import UiDatePicker from './UiDatePicker.vue';
import type { Primitive } from '@muyun/web-contracts';

defineOptions({ name: 'UiInput', inheritAttrs: false });

const props = defineProps<{
  value?: Primitive;
  type?: 'text' | 'password' | 'email' | 'search' | 'number' | 'url' | 'date' | 'datetime-local';
  placeholder?: string;
  disabled?: boolean;
  invalid?: boolean;
  autofocus?: boolean;
  allowClear?: boolean;
  /** Enables the reveal/hide icon for password inputs; visibility is local to the mounted input. */
  visibilityToggle?: boolean;
  autocomplete?: string;
  required?: boolean;
  step?: string | number;
  ariaLabel?: string;
  ariaDescribedby?: string;
}>();

const language = useLanguageContext();

function renderVisibilityToggle(visible: boolean) {
  const label = visible
    ? language.t('platform.form.hide-password', '隐藏密码')
    : language.t('platform.form.show-password', '显示密码');
  return h(
    'button',
    {
      type: 'button',
      disabled: props.disabled,
      title: label,
      'aria-label': label,
      // Keyboard activation belongs to this button, not the input's keydown contract.
      onKeydown: (event: KeyboardEvent) => event.stopPropagation(),
    },
    [h(visible ? EyeInvisibleOutlined : EyeOutlined, { 'aria-hidden': true })],
  );
}

const emit = defineEmits<{
  'update:value': [value: string];
  blur: [event: FocusEvent];
  focus: [event: FocusEvent];
  keydown: [event: KeyboardEvent];
}>();
</script>

<template>
  <UiDatePicker
    v-if="type === 'date' || type === 'datetime-local'"
    :value="value == null ? undefined : String(value)"
    :mode="type === 'date' ? 'date' : 'datetime'"
    :precision="step != null && Number(step) >= 60 ? 'minute' : 'second'"
    :placeholder="placeholder"
    :disabled="disabled"
    :invalid="invalid"
    :autofocus="autofocus"
    :allow-clear="allowClear ?? true"
    :required="required"
    :aria-label="ariaLabel"
    :aria-describedby="ariaDescribedby"
    :class="$attrs.class"
    :style="$attrs.style"
    @blur="emit('blur', $event)"
    @focus="emit('focus', $event)"
    @keydown="emit('keydown', $event)"
    @update:value="emit('update:value', $event)"
  />
  <component
    :is="type === 'password' && visibilityToggle ? AInput.Password : AInput"
    v-else
    v-bind="type === 'password' && visibilityToggle ? { iconRender: renderVisibilityToggle } : {}"
    :value="String(value ?? '')"
    :type="type"
    :placeholder="placeholder"
    :disabled="disabled"
    :status="invalid ? 'error' : undefined"
    :aria-invalid="invalid || undefined"
    :autofocus="autofocus"
    :allow-clear="allowClear"
    :autocomplete="autocomplete"
    :required="required"
    :step="step"
    :aria-label="ariaLabel"
    :aria-describedby="ariaDescribedby"
    :class="[$attrs.class, { 'ui-input--password-toggle': type === 'password' && visibilityToggle }]"
    :style="$attrs.style"
    @blur="emit('blur', $event)"
    @focus="emit('focus', $event)"
    @keydown="emit('keydown', $event)"
    @update:value="emit('update:value', $event)"
  />
</template>

<style scoped>
.ui-input--password-toggle {
  padding-block: 0;
  padding-inline-end: 2px;
}

/* Ant Design Vue assigns its own class to the rendered password button. */
.ui-input--password-toggle :deep(.ant-input-password-icon) {
  display: inline-grid;
  inline-size: 36px;
  block-size: 36px;
  max-block-size: var(--ui-input-visibility-max-block-size, none);
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: 4px;
  color: var(--muyun-support-text-muted, #595959);
  background: transparent;
  font-size: 14px;
  cursor: pointer;
}

.ui-input--password-toggle :deep(.ant-input-password-icon:hover:not(:disabled)) {
  color: var(--muyun-support-text, #262626);
  background: var(--muyun-support-elevated, #f5f5f5);
}

.ui-input--password-toggle :deep(.ant-input-password-icon:focus-visible) {
  outline: 2px solid var(--muyun-primary, #1677ff);
  outline-offset: -2px;
}

.ui-input--password-toggle :deep(.ant-input-password-icon:disabled) {
  color: var(--muyun-support-disabled-text, #8c8c8c);
  cursor: not-allowed;
}
</style>
