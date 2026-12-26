<script setup lang="ts">
import { computed } from 'vue';
import type { Role, RoleSharePolicy } from '@muyun/web-contracts';
import { useLanguageContext } from '@muyun/web-core';
import { UiInput, UiTextArea, UiSelect } from '@muyun/vue-ui-antdv';
import type { RoleFormMode } from './useRoleManagement';
import { rolePresentation } from './rolePresentation';
import RoleGroupMemberSelector from './RoleGroupMemberSelector.vue';

const props = defineProps<{
  record: Role;
  mode?: RoleFormMode;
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
        :placeholder="t('platform.role.name-example', '例如，销售主管')"
        @update:value="change({ title: $event })"
      />
    </label>
    <p v-if="mode === 'copy'">
      {{
        t(
          'platform.role.copy-info',
          '在相同管理范围复制功能权限、数据范围和说明。不会复制成员或加入原有角色组。',
        )
      }}
    </p>
    <template v-else>
      <fieldset v-if="mode === 'standard'">
        <legend>{{ t('platform.role.who', '这个角色分配给谁？') }}</legend>
        <label :class="{ chosen: record.assignmentType === 'employment' }">
          <input
            :checked="record.assignmentType === 'employment'"
            type="radio"
            name="assignmentType"
            value="employment"
            :disabled="disabled"
            @change="change({ assignmentType: 'employment' })"
          />
          <span
            >{{ t('platform.role.by-job', '按任职分配') }} · {{ t('platform.role.recommended', '推荐')
            }}<small>{{
              t('platform.role.job-help', '适合岗位职责。可按任职所在部门、机构限制数据。')
            }}</small></span
          >
        </label>
        <label :class="{ chosen: record.assignmentType === 'account' }">
          <input
            :checked="record.assignmentType === 'account'"
            type="radio"
            name="assignmentType"
            value="account"
            :disabled="disabled"
            @change="change({ assignmentType: 'account' })"
          />
          <span
            >{{ t('platform.role.by-account', '按账号分配')
            }}<small>{{
              t('platform.role.account-help', '适合与岗位无关的权限。可按本人归属、负责或参与限制数据。')
            }}</small></span
          >
        </label>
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
          <span>{{ t('platform.navigator.management-scope', '管理范围') }}</span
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
fieldset,
fieldset label span {
  display: grid;
  gap: 8px;
  min-width: 0;
}
.role-form {
  gap: 18px;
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
fieldset label {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 12px;
  border: 1px solid var(--muyun-border-color);
  border-radius: 8px;
  cursor: pointer;
}
fieldset label span {
  gap: 3px;
}
fieldset label.chosen {
  border-color: var(--muyun-primary);
  background: var(--muyun-selected);
}
input[type='radio'] {
  margin-top: 4px;
  accent-color: var(--muyun-primary);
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
