<script setup lang="ts">
import { computed } from 'vue';
import type { Role, RoleSharePolicy } from '@muyun/web-contracts';
import { useLanguageContext } from '@muyun/web-core';
import { UiInput, UiRadioGroup, UiTextArea, UiSelect } from '@muyun/vue-ui-antdv';
import type { RoleFormMode } from './useRoleManagement';
import { rolePresentation } from './rolePresentation';
import RoleGroupMemberSelector from './RoleGroupMemberSelector.vue';

const props = defineProps<{
  record: Role;
  mode?: RoleFormMode;
  sharedCopy?: boolean;
  shared?: boolean;
  disabled?: boolean;
  scope?: string;
  candidates: Role[];
}>();
const emit = defineEmits<{ 'update:record': [record: Role] }>();
function change(fields: Partial<Role>) {
  if (!props.disabled) emit('update:record', { ...props.record, ...fields });
}
const language = useLanguageContext();
const t = language.t;
const { assignment } = rolePresentation(language);
const assignmentOptions = computed(() => [
  {
    value: 'employment',
    label: t('platform.role.by-job', '按任职分配'),
    description: t('platform.role.job-help', '绑定具体任职，可按本人、所在部门或机构限定数据范围。'),
  },
  {
    value: 'account',
    label: t('platform.role.by-account', '按账号分配'),
    description: t('platform.role.account-help', '直接授予账号，不随任职变化。'),
  },
]);
const shareOptions = computed<{ label: string; value: RoleSharePolicy }[]>(() => {
  const own = { value: 'private' as const, label: t('platform.role.private', '仅限当前范围') };
  switch (props.record.ownerScopeType) {
    case 'platform':
      return [own, { value: 'platform', label: t('platform.role.platform-wide', '所有租户均可使用') }];
    case 'organization':
      return [own, { value: 'ownerAndChildren', label: t('platform.role.org-tree', '本机构及下级') }];
    case 'tenant':
      return [own, { value: 'tenant', label: t('platform.role.tenant-wide', '整个租户') }];
    default:
      return [];
  }
});
</script>
<template>
  <div class="role-form">
    <label
      >{{
        record.roleKind === 'group'
          ? t('platform.role.group-name', '角色组名称')
          : t('platform.role.role-name', '角色名称')
      }}
      <UiInput
        :value="record.title"
        :autofocus="!!mode"
        required
        :disabled="disabled"
        @update:value="change({ title: $event })"
      />
    </label>
    <p v-if="mode === 'copy' && sharedCopy">
      <strong>{{ t('platform.role.copy-target', '复制到「{target}」', { target: scope || '' }) }}</strong
      ><br />
      {{
        t(
          'platform.role.shared-copy',
          '副本归当前机构私有，不复制成员，也不会跟随原角色变化。权限无法完整复制时会取消创建。',
        )
      }}
    </p>
    <p v-else-if="mode === 'copy'">
      {{
        t(
          'platform.role.copy-info',
          '在相同管理范围复制功能权限、数据范围和说明。不会复制成员或加入原有角色组。',
        )
      }}
    </p>
    <template v-else>
      <fieldset v-if="mode === 'standard'">
        <legend>{{ t('platform.role.assignment', '分配方式') }}</legend>
        <UiRadioGroup
          appearance="cards"
          :aria-label="t('platform.role.assignment', '分配方式')"
          :options="assignmentOptions"
          :value="record.assignmentType"
          :disabled="disabled"
          @update:value="change({ assignmentType: $event === 'account' ? 'account' : 'employment' })"
        />
        <small>{{ t('platform.role.fixed', '创建后不能更改分配方式和管理范围。') }}</small>
      </fieldset>
      <template v-else-if="mode === 'group'">
        <p>
          {{
            t('platform.role.group-help', '角色组按任职分配，组合多个普通角色。每个角色保留自己的数据范围。')
          }}
        </p>
        <RoleGroupMemberSelector
          :value="record.memberRoleIds"
          :candidates="candidates"
          :disabled="disabled"
          @update:value="change({ memberRoleIds: $event })"
        />
      </template>
      <div v-else class="assignment">
        <span>{{ t('platform.role.assignment', '分配方式') }}</span
        ><strong>{{ assignment(record) }}</strong
        ><small>{{ t('platform.role.fixed', '创建后不能更改分配方式和管理范围。') }}</small>
      </div>
      <label
        >{{ t('platform.role.description', '说明')
        }}<UiTextArea
          :value="record.description"
          :disabled="disabled"
          :rows="3"
          :placeholder="t('platform.role.purpose', '补充这个角色的职责或使用场景')"
          @update:value="change({ description: $event })"
      /></label>
      <details :open="!mode">
        <summary>{{ t('platform.role.advanced', '高级设置') }}</summary>
        <div class="assignment">
          <span>{{
            shared
              ? t('platform.role.using-organization', '使用机构')
              : t('platform.navigator.management-scope', '管理范围')
          }}</span
          ><strong>{{ scope }}</strong>
        </div>
        <label
          >{{ t('platform.role.share', '角色可用范围')
          }}<UiSelect
            :options="shareOptions"
            :value="record.sharePolicy"
            :allow-clear="false"
            :disabled="disabled"
            @update:value="change({ sharePolicy: shareOptions.find((o) => o.value === $event)?.value })"
        /></label>
        <small>{{
          t('platform.role.share-help', '决定在哪里可以分配该角色。成员能操作哪些记录，仍由数据范围决定。')
        }}</small>
      </details>
    </template>
  </div>
</template>
<style scoped>
.role-form,
label,
fieldset {
  display: grid;
  gap: 8px;
  min-width: 0;
}
.role-form {
  gap: 16px;
  max-width: 650px;
  padding: 12px 0;
}
fieldset,
legend {
  padding: 0;
  margin: 0;
  border: 0;
  font: inherit;
}
legend {
  margin-bottom: 8px;
}
small,
p {
  font-size: 13px;
  color: var(--muyun-text-muted);
  margin: 0;
  line-height: 1.6;
}
summary {
  cursor: pointer;
  color: var(--muyun-primary);
}
details .assignment {
  margin: 14px 0;
}
details small {
  display: block;
  margin-top: 6px;
}
.assignment {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 12px;
  align-items: center;
}
.assignment span {
  color: var(--muyun-text-muted);
}
</style>
