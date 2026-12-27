<script setup lang="ts">
import { recordPresentationLabel, useLanguageContext } from '@muyun/web-core';
import { computed } from 'vue';
import { UiSelect } from '@muyun/vue-ui-antdv';
import type { OptionValue, OptionValueList, Role } from '@muyun/web-contracts';

const language = useLanguageContext();

defineOptions({ name: 'RoleGroupMemberSelector' });

const props = withDefaults(
  defineProps<{
    value?: string;
    candidates: Role[];
    currentRoleId?: string;
    disabled?: boolean;
  }>(),
  {
    value: undefined,
    currentRoleId: undefined,
    disabled: false,
  },
);

const emit = defineEmits<{
  'update:value': [value: string | undefined];
}>();

const selectedRoleIds = computed(() => parseRoleIds(props.value));
const options = computed(() => {
  const active = props.candidates
    .filter(
      (role) =>
        role.assignmentType === 'employment' &&
        role.roleKind === 'standard' &&
        role.id &&
        role.id !== props.currentRoleId,
    )
    .map((role) => ({
      label: roleTitle(role),
      value: role.id!,
    }));
  const available = new Set(active.map((item) => item.value));
  // Preserve an existing inactive or out-of-scope association until the administrator explicitly removes it.
  const inactive = selectedRoleIds.value
    .filter((id) => !available.has(id))
    .map((id) => ({
      value: id,
      label: language.t('platform.role.inactive-inclusion', '已停用或不可用的角色'),
    }));
  return [...active, ...inactive];
});

function updateValue(value: OptionValue | OptionValueList | null) {
  if (!Array.isArray(value)) {
    emit('update:value', undefined);
    return;
  }
  const normalized = value.map((item) => String(item).trim()).filter(Boolean);
  emit('update:value', normalized.length > 0 ? normalized.join(',') : undefined);
}

function parseRoleIds(value: unknown) {
  if (Array.isArray(value)) {
    return value.map((item) => String(item).trim()).filter(Boolean);
  }
  if (typeof value !== 'string') {
    return [];
  }
  return value
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean);
}

function roleTitle(record: Partial<Role> | undefined) {
  return String(
    (record && recordPresentationLabel(record, 'title', language)) ??
      record?.id ??
      language.t('platform.screen.RoleManagementView.role', '角色'),
  );
}
</script>

<template>
  <label class="role-group-member-selector">
    <span class="role-group-member-selector-label">{{
      language.t('platform.screen.RoleManagementView.member-roles', '成员角色')
    }}</span>
    <UiSelect
      mode="multiple"
      show-search
      :value="selectedRoleIds"
      :options="options"
      :placeholder="
        language.t('platform.screen.RoleGroupMemberSelector.select-member-roles', '请选择成员角色')
      "
      :disabled="disabled"
      :allow-clear="true"
      @update:value="updateValue"
    />
  </label>
</template>

<style scoped>
.role-group-member-selector {
  display: grid;
  gap: 6px;
  color: var(--muyun-text-muted);
  font-size: 13px;
}

.role-group-member-selector-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
</style>
