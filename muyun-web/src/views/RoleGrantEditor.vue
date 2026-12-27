<script setup lang="ts">
import { computed, ref, useId } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { RoleGrantTerms } from '@muyun/web-contracts';
import { RecordFieldLabel, useZonedDateTimeField } from '@muyun/platform-components';
import { UiDatePicker, UiError, UiModal, UiRadioGroup, UiTextArea } from '@muyun/vue-ui-antdv';
import type { GrantEdit } from './useRoleGrantDraft';

const props = defineProps<{ edit: GrantEdit }>();
const emit = defineEmits<{ apply: [value: RoleGrantTerms]; cancel: [] }>();
const t = useLanguageContext().t;
const deadline = ref(props.edit.terms.expiresAt || null);
const reason = ref(props.edit.terms.reason ?? '');
const mode = ref(deadline.value ? 'until' : 'permanent');
const options = computed(() => [
  { value: 'permanent', label: t('platform.role.permanent', '长期有效') },
  { value: 'until', label: t('platform.role.specific-time', '指定截止时间') },
]);
const { calendar, zone, invalidCalendar } = useZonedDateTimeField(
  () => deadline.value,
  (instant) => {
    deadline.value = instant;
  },
);
const errorId = useId();
const checkedAt = ref(Date.now());
const invalid = computed(() => {
  if (mode.value !== 'until') return '';
  if (invalidCalendar.value) return t('platform.role.invalid-time', '所选时间在当前时区不存在，请重新选择。');
  if (deadline.value && !(Date.parse(deadline.value) > checkedAt.value))
    return t('platform.role.future-time', '请选择晚于当前时间的截止时间。');
  return '';
});
const disabled = computed(
  () => !!invalid.value || (mode.value === 'until' && !deadline.value) || reason.value.length > 240,
);
function apply() {
  checkedAt.value = Date.now();
  if (disabled.value) return;
  emit('apply', {
    expiresAt: mode.value === 'until' ? deadline.value : null,
    reason: reason.value.trim() || null,
  });
}
</script>

<template>
  <UiModal
    open
    :title="t('platform.role.grant-period', '授权期限')"
    :width="460"
    scroll-content
    :confirm-disabled="disabled"
    :confirm-text="t('platform.role.apply', '应用到草稿')"
    @confirm="apply"
    @cancel="emit('cancel')"
  >
    <div class="edit-grant">
      <strong>{{ edit.title }}</strong>
      <UiRadioGroup
        v-model:value="mode"
        :options="options"
        :aria-label="t('platform.role.grant-period', '授权期限')"
      />
      <label v-if="mode === 'until'">
        <RecordFieldLabel required
          >{{ t('platform.role.deadline', '截止时间') }} ({{ zone }})</RecordFieldLabel
        >
        <UiDatePicker
          v-model:value="calendar"
          mode="datetime"
          :show-now="false"
          initial-time="midnight"
          :placeholder="t('platform.role.pick-deadline', '选择日期和时间')"
          required
          :aria-label="t('platform.role.deadline', '截止时间')"
          :invalid="!!invalid"
          :aria-describedby="invalid ? errorId : undefined"
        />
        <UiError v-if="invalid" :id="errorId" inline :message="invalid" />
      </label>
      <label>
        <RecordFieldLabel>{{ t('platform.role.grant-reason', '授权事由（选填）') }}</RecordFieldLabel>
        <UiTextArea v-model:value="reason" :rows="2" :maxlength="240" />
      </label>
    </div>
  </UiModal>
</template>

<style scoped>
.edit-grant,
label {
  display: grid;
  gap: 8px;
  min-width: 0;
}
.edit-grant {
  padding-top: 8px;
  gap: 16px;
  overflow-wrap: anywhere;
}
</style>
