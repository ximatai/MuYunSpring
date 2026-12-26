<script setup lang="ts">
import { computed } from 'vue';
import { formatPlatformDateTime, useLanguageContext, usePlatformTimeZoneContext } from '@muyun/web-core';
import { UiButton } from '@muyun/vue-ui-antdv';
import type { RoleGrantTerms } from '@muyun/web-contracts';

const props = defineProps<{
  terms?: RoleGrantTerms & { expired?: boolean; pending?: boolean };
  showPermanent?: boolean;
  expired?: boolean;
  editable?: string;
  changed?: boolean;
  disabled?: boolean;
}>();
const emit = defineEmits<{ edit: [] }>();
const language = useLanguageContext();
const t = language.t;
const zone = usePlatformTimeZoneContext();
const past = computed(() => props.expired || props.terms?.expired);
const date = computed(() => {
  const instant = props.terms?.expiresAt;
  if (!instant) return;
  return formatPlatformDateTime(instant, {
    language,
    timeZone: zone?.value,
    precision: /:00(?:\.0+)?(?:Z|[+-]\d\d:\d\d)$/.test(instant) ? 'minute' : 'second',
  });
});
const label = computed(() => {
  if (past.value)
    return props.editable
      ? t('platform.role.renew-expired', '已到期 · 续期')
      : t('platform.role.expired', '已到期');
  return date.value
    ? t('platform.role.until', '至 {time}', { time: date.value.text })
    : t('platform.role.permanent', '长期有效');
});
const suggestPeriod = computed(() => props.terms?.pending && !date.value && !past.value);
const buttonLabel = computed(() =>
  suggestPeriod.value ? t('platform.role.set-period', '长期有效 · 设置期限和事由') : label.value,
);
const action = computed(() =>
  t('platform.role.edit-period', '设置「{name}」的授权期限和事由', { name: props.editable }),
);
const title = computed(() =>
  [props.editable && action.value, date.value?.text, date.value?.timeZone, props.terms?.reason]
    .filter(Boolean)
    .join(' · '),
);
</script>

<template>
  <UiButton
    v-if="editable"
    class="validity"
    :class="{ changed, expired: past }"
    type="link"
    size="small"
    icon-name="clock"
    :title="title"
    :aria-label="suggestPeriod ? [buttonLabel, editable].join(' · ') : [action, label].join(' · ')"
    :danger="past"
    :disabled="disabled"
    @click="emit('edit')"
  >
    {{ buttonLabel }}
  </UiButton>
  <small v-else-if="date || past || showPermanent" :class="{ expired: past }" :title="title">{{
    label
  }}</small>
</template>

<style scoped>
.validity {
  font-size: 13px;
  max-width: 100%;
  height: auto;
  min-height: 24px;
  white-space: normal;
  text-align: start;
}
.validity.changed {
  font-weight: 600;
}
small {
  color: var(--muyun-text-muted);
  font-size: 13px;
}
.validity.expired,
.expired {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
}
</style>
