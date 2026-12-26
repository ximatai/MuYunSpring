<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watchEffect } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { PersonRoles, RoleAssignmentType, RoleKind } from '@muyun/web-contracts';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { UiButton, UiEmpty, UiSelect, UiSpin, confirmAction } from '@muyun/vue-ui-antdv';
import { handlePlatformActionSuccess, presentPlatformError } from '@muyun/platform-components';
import { useWorkspaceViewUnsavedState } from '@muyun/platform-workbench';
import { usePermissionInspection } from '../../views/permissionQueryWorkspaceView';
import { createRoleGrantClient } from '../../views/roleGrantClient';
import { changesForPerson, direct, membershipLabels } from '../../views/roleMembership';

const props = defineProps<{ context: ModulePageDrawerContext }>();
const language = useLanguageContext();
const t = language.t;
const { job, person, source, roleNames } = membershipLabels(language);
const { inspect, canNavigate } = usePermissionInspection();
const module = props.context.module;
const client = createRoleGrantClient(module.http);
const type: RoleAssignmentType = module.moduleAlias === 'iam.user' ? 'account' : 'employment';
const personId = String(props.context.record?.id ?? '');
const value = shallowRef<PersonRoles>();
const chosen = ref(new Map<string, string[]>());
const loading = ref(false);
const saving = ref(false);
const names = computed(() =>
  roleNames(
    [
      ...(value.value?.assignments ?? []).map((r) => ({ id: r.roleId, title: r.roleTitle })),
      ...(value.value?.choices ?? []),
    ],
    value.value?.roleOrigins,
  ),
);
function displayName(id: string, title: string, kind: RoleKind) {
  const name = names.value.get(id) ?? title;
  return kind === 'group' ? t('platform.role.group-title', '{name}（角色组）', { name }) : name;
}
const choices = computed(() =>
  (value.value?.choices ?? []).map((c) => ({
    value: c.id,
    label: displayName(c.id, c.title, c.roleKind),
  })),
);
const editableIds = computed(() => new Set(choices.value.map((c) => c.value)));
const changes = computed(() =>
  changesForPerson(value.value?.assignments ?? [], type, chosen.value, editableIds.value),
);
const dirty = computed(() => changes.value.length > 0);
const assignedElsewhere = computed(() =>
  (value.value?.assignments ?? []).filter(
    (r) => r.type !== type || !direct(r) || !editableIds.value.has(r.roleId),
  ),
);
const busy = computed(() => loading.value || saving.value);
let active = true;
function reset() {
  const selections = new Map<string, string[]>();
  if (value.value)
    for (const item of value.value.subjects) {
      selections.set(
        item.id,
        value.value.assignments
          .filter(
            (r) =>
              r.type === type && r.subject.id === item.id && direct(r) && editableIds.value.has(r.roleId),
          )
          .map((r) => r.roleId),
      );
    }
  chosen.value = selections;
}
async function load() {
  if (!personId || module.can('manageRoles', personId) !== true) return;
  loading.value = true;
  try {
    const result = await client.personRoles(personId, type);
    if (!active) return;
    value.value = result;
    reset();
  } catch (cause) {
    if (active) presentPlatformError(cause, { language, source: 'person-roles', phase: 'load' });
  } finally {
    loading.value = false;
  }
}
function update(id: string, items: unknown) {
  chosen.value.set(id, Array.isArray(items) ? items.map(String) : []);
}
async function save() {
  if (!value.value || busy.value || !dirty.value || module.can('manageRoles', personId) !== true) return;
  const removed = changes.value.filter((r) => r.removeGrantId).length;
  if (
    !(await confirmAction(
      {
        title: t('platform.role.save-person', '保存角色分配'),
        content: t(
          'platform.role.members-impact',
          '新增 {added} 条，移除 {removed} 条。移除当前分配后，其他来源仍可能提供相同权限。',
          { added: changes.value.length - removed, removed },
        ),
        details: {
          title: t('platform.role.assignment-review', '分配明细'),
          expanded: changes.value.length <= 3,
          lines: changes.value.map((row) => {
            const target = value.value!.subjects.find((s) => s.id === row.subjectId)!;
            return [
              row.removeGrantId
                ? t('platform.role.remove-assignment', '移除')
                : t('platform.role.add-assignment', '添加'),
              person(target),
              type === 'employment' ? job(target) : '',
              choices.value.find((o) => o.value === row.roleId)?.label,
            ]
              .filter(Boolean)
              .join(' · ');
          }),
        },
        okText: t('platform.role.save', '保存'),
      },
      language,
    ))
  )
    return;
  saving.value = true;
  props.context.setCloseBlocked(true);
  try {
    const receipt = await client.savePersonRoles(personId, type, changes.value);
    await handlePlatformActionSuccess(receipt, {
      language,
      source: 'person-roles',
      phase: 'action',
      fallbackMessage: t('platform.role.members-saved', '角色成员已保存'),
    });
    chosen.value.clear();
    value.value = undefined;
    props.context.refreshDetailExtensions();
    await load();
  } catch (cause) {
    presentPlatformError(cause, { language, source: 'person-roles', phase: 'action' });
  } finally {
    saving.value = false;
    props.context.setCloseBlocked(false);
  }
}
props.context.setBeforeClose(
  () =>
    !dirty.value ||
    confirmAction({ title: t('platform.role.discard-title', '放弃未保存的修改？'), danger: true }, language),
);
useWorkspaceViewUnsavedState(
  () => t('platform.role.assign', '管理角色'),
  () => dirty.value,
  () => saving.value,
);
watchEffect(() => {
  const count = changes.value.length;
  props.context.setOperation({
    summary: count ? t('platform.role.change-count', '待保存 {count} 项修改', { count }) : undefined,
    actions: [
      {
        key: 'reset',
        label: t('platform.role.reset', '撤销修改'),
        disabled: busy.value || !count,
        run: reset,
      },
      {
        key: 'save',
        label: t('platform.role.save-person', '保存角色分配'),
        emphasis: 'primary',
        disabled: busy.value || !count,
        loading: saving.value,
        run: save,
      },
    ],
  });
});
onMounted(() => void load());
onBeforeUnmount(() => {
  active = false;
  props.context.setBeforeClose(undefined);
  props.context.setOperation(undefined);
});
</script>
<template>
  <UiSpin v-if="loading" :tip="t('platform.role.loading', '正在加载角色')" />
  <UiButton v-else-if="!value" @click="load">{{ t('platform.role.retry', '重新加载') }}</UiButton>
  <div v-else class="person-roles">
    <header>
      <h3>
        {{
          type === 'account'
            ? t('platform.role.account-roles', '直接分配的账号角色')
            : t('platform.role.job-roles', '按任职分配角色')
        }}
      </h3>
      <UiButton
        v-if="value.userId && canNavigate"
        type="link"
        icon-name="search"
        :disabled="busy"
        @click="inspect(value.userId, value.tenantId)"
      >
        {{
          dirty
            ? t('platform.role.saved-lookup', '查询已生效权限')
            : t('platform.role.inspection', '权限查询')
        }}
      </UiButton>
    </header>
    <p>
      {{
        type === 'account'
          ? t('platform.role.reverse-account-help', '选择与任职无关的角色。岗位职责请在职员详情中分配。')
          : t('platform.role.reverse-job-help', '每条任职独立分配，可以同时选择多个角色或角色组。')
      }}
    </p>
    <UiEmpty v-if="!value.subjects.length" :description="t('platform.role.no-position', '暂无有效任职')" />
    <label v-for="s in value.subjects" :key="s.id">
      <strong>{{ type === 'account' ? person(s) : job(s) }}</strong>
      <small v-if="!s.active">{{ t('platform.role.inactive-member', '该账号或任职已不可用') }}</small>
      <UiSelect
        mode="multiple"
        show-search
        :options="choices"
        :value="chosen.get(s.id)"
        :disabled="busy || !s.active"
        :placeholder="t('platform.role.choose-roles', '选择角色')"
        @update:value="update(s.id, $event)"
      />
    </label>
    <section v-if="assignedElsewhere.length">
      <h3>{{ t('platform.role.other-sources', '其他来源的角色') }}</h3>
      <p>
        {{ t('platform.role.read-only-source', '以下分配只能在对应的账号、任职、角色组或同步来源中调整。') }}
      </p>
      <div
        v-for="row in assignedElsewhere"
        :key="[row.roleId, row.subject.id, row.grantId, row.groupId].join(':')"
        class="origin"
      >
        <strong>{{ displayName(row.roleId, row.roleTitle, row.roleKind) }}</strong
        ><span>{{ source(row, names) }}</span>
        <small>{{ row.type === 'account' ? person(row.subject) : job(row.subject) }}</small>
      </div>
    </section>
  </div>
</template>
<style scoped>
.person-roles {
  padding: 4px 0;
  font-size: 14px;
}
header,
.origin {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
h3 {
  font-size: 16px;
  margin: 0;
  font-weight: 600;
}
p,
small,
.origin span {
  font-size: 13px;
  color: var(--muyun-text-muted);
  line-height: 1.6;
}
p {
  margin: 8px 0 14px;
}
label {
  display: grid;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--muyun-border-color);
  border-radius: 6px;
  margin: 12px 0;
}
label :deep(.ant-select) {
  min-width: 0;
}
section {
  margin-top: 28px;
}
.origin {
  padding: 12px 0;
  border-top: 1px solid var(--muyun-border-color);
}
.origin small {
  flex-basis: 100%;
}
</style>
