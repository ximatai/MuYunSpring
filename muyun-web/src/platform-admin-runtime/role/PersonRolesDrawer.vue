<script setup lang="ts">
import {
  computed,
  onActivated,
  onDeactivated,
  onBeforeUnmount,
  onMounted,
  ref,
  shallowRef,
  watchEffect,
} from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import type { PersonRoles, RoleAssignmentType, RoleKind } from '@muyun/web-contracts';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { UiButton, UiEmpty, UiSelect, UiSpin, confirmAction } from '@muyun/vue-ui-antdv';
import { handlePlatformActionSuccess, presentPlatformError } from '@muyun/platform-components';
import { useWorkspaceViewUnsavedState } from '@muyun/platform-workbench';
import RoleGrantEditor from '../../views/RoleGrantEditor.vue';
import RoleGrantValidity from '../../views/RoleGrantValidity.vue';
import { useRoleGrantDraft } from '../../views/useRoleGrantDraft';
import RoleSourceLink from '../../views/RoleSourceLink.vue';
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
const verifiedChange = shallowRef<{ userId: string; tenantId: string }>();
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
const grants = useRoleGrantDraft(
  () => value.value?.assignments ?? [],
  () => type,
);
const { editing } = grants;
const changes = computed(() =>
  changesForPerson(
    value.value?.assignments ?? [],
    type,
    chosen.value,
    editableIds.value,
    value.value?.userId,
    grants.draft,
  ),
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
  grants.reset();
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
  value.value = undefined;
  chosen.value.clear();
  if (!personId || module.can('manageRoles', personId) !== true) return;
  loading.value = true;
  try {
    const result = await client.personRoles(personId, type);
    if (!active) return;
    if (
      verifiedChange.value &&
      (result.tenantId !== verifiedChange.value.tenantId || result.userId !== verifiedChange.value.userId)
    )
      verifiedChange.value = undefined;
    value.value = result;
    reset();
  } catch (cause) {
    if (active) presentPlatformError(cause, { language, source: 'person-roles', phase: 'load' });
  } finally {
    loading.value = false;
  }
}
function inactiveAssignments(subjectId: string) {
  return (value.value?.assignments ?? []).filter(
    (row) =>
      row.subject.id === subjectId && row.type === type && direct(row) && editableIds.value.has(row.roleId),
  );
}
function toggleRemoval(subjectId: string, roleId: string) {
  const activeIds = chosen.value.get(subjectId) ?? [];
  update(
    subjectId,
    activeIds.includes(roleId) ? activeIds.filter((id) => id !== roleId) : [...activeIds, roleId],
  );
}
function update(id: string, items: unknown) {
  const selected = Array.isArray(items) ? items.map(String) : [];
  for (const key of chosen.value.get(id) ?? []) if (!selected.includes(key)) grants.forget(key, id);
  chosen.value.set(id, selected);
}
async function save() {
  if (!value.value || busy.value || !dirty.value || module.can('manageRoles', personId) !== true) return;
  const submitted = changes.value;
  if (!grants.validate(submitted)) return;
  const review = grants.review(submitted, t('platform.role.assignment-review', '分配明细'));
  if (
    !(await confirmAction(
      {
        title: t('platform.role.save-person', '保存角色分配'),
        content: review.content,
        details: {
          title: review.title,
          expanded: review.expanded,
          lines: submitted.map((row) => {
            const target = value.value!.subjects.find((s) => s.id === row.subjectId)!;
            return [
              grants.verb(row),
              person(target),
              type === 'employment' ? job(target) : '',
              choices.value.find((o) => o.value === row.roleId)?.label,
              grants.details(row),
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
  if (!active || submitted !== changes.value || busy.value || module.can('manageRoles', personId) !== true)
    return;
  if (!grants.validate(submitted)) return;
  saving.value = true;
  props.context.setCloseBlocked(true);
  try {
    const { userId, tenantId } = value.value;
    const receipt = await client.savePersonRoles(personId, type, submitted);
    await handlePlatformActionSuccess(receipt, {
      language,
      source: 'person-roles',
      phase: 'action',
      fallbackMessage: t('platform.role.members-saved', '角色成员已保存'),
    });
    chosen.value.clear();
    value.value = undefined;
    verifiedChange.value =
      userId && (typeof receipt === 'number' ? receipt : receipt.data) === submitted.length
        ? { userId, tenantId }
        : undefined;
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
let returning = false;
onDeactivated(() => {
  returning = true;
});
onActivated(() => {
  if (returning && !dirty.value && !busy.value) void load();
  returning = false;
});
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
            : verifiedChange
              ? t('platform.role.verify', '验证权限')
              : t('platform.role.inspection', '权限查询')
        }}
      </UiButton>
    </header>
    <UiEmpty v-if="!value.subjects.length" :description="t('platform.role.no-position', '暂无有效任职')" />
    <div v-for="s in value.subjects" :key="s.id" class="subject">
      <strong>{{ type === 'account' ? person(s) : job(s) }}</strong>
      <small v-if="!s.active">{{ t('platform.role.inactive-member', '该账号或任职已不可用') }}</small>
      <UiSelect
        v-if="s.active"
        class="role-select"
        mode="multiple"
        show-search
        :options="choices"
        :value="chosen.get(s.id)"
        :aria-label="type === 'account' ? person(s) : job(s)"
        :disabled="busy"
        :placeholder="t('platform.role.choose-roles', '选择角色')"
        @update:value="update(s.id, $event)"
      >
        <template #selectedLabel="{ value: id, label, disabled }">
          <span v-if="disabled">{{ label }}</span>
          <RoleSourceLink
            v-else
            :tenant-id="value.tenantId"
            :role-id="String(id)"
            :origin="value.roleOrigins?.[String(id)]"
            :title="String(label)"
          />
          <RoleGrantValidity
            :terms="grants.period(String(id), s.id)"
            :changed="!!grants.draft(String(id), s.id)"
            :editable="disabled ? undefined : String(label)"
            @edit="
              grants.edit(String(id), s.id, [label, type === 'account' ? person(s) : job(s)].join(' · '))
            "
          />
        </template>
      </UiSelect>
      <template v-else>
        <div v-for="row in inactiveAssignments(s.id)" :key="row.grantId" class="origin">
          <span :class="{ removing: !chosen.get(s.id)?.includes(row.roleId) }">
            {{ displayName(row.roleId, row.roleTitle, row.roleKind) }}
          </span>
          <RoleGrantValidity :terms="row" :expired="grants.expired(row)" />
          <UiButton
            type="text"
            size="small"
            :disabled="busy"
            :danger="chosen.get(s.id)?.includes(row.roleId)"
            @click="toggleRemoval(s.id, row.roleId)"
          >
            {{
              chosen.get(s.id)?.includes(row.roleId)
                ? t('platform.role.detach', '移除')
                : t('platform.role.undo', '撤销')
            }}
          </UiButton>
        </div>
      </template>
    </div>
    <section v-if="assignedElsewhere.length">
      <h3>{{ t('platform.role.other-sources', '其他来源（只读）') }}</h3>
      <div
        v-for="row in assignedElsewhere"
        :key="[row.roleId, row.subject.id, row.grantId, row.groupId].join(':')"
        class="origin"
      >
        <RoleSourceLink
          :tenant-id="value.tenantId"
          :role-id="row.roleId"
          :origin="value.roleOrigins?.[row.roleId]"
          :title="displayName(row.roleId, row.roleTitle, row.roleKind)"
        />
        <span>{{ source(row, names) }}</span>
        <RoleGrantValidity :terms="row" :expired="grants.expired(row)" />
        <small>{{ row.type === 'account' ? person(row.subject) : job(row.subject) }}</small>
      </div>
    </section>
    <RoleGrantEditor v-if="editing" :edit="editing" @apply="grants.apply" @cancel="editing = undefined" />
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
small,
.origin span {
  font-size: 13px;
  color: var(--muyun-text-muted);
  line-height: 1.6;
}
.subject {
  display: grid;
  gap: 8px;
  padding: 12px;
  border-radius: 6px;
  margin: 12px 0;
}
.subject :deep(.role-select) {
  min-width: 0;
}
section {
  margin-top: 28px;
}
.origin {
  padding: 12px 0;
  border-top: 1px solid var(--muyun-border);
}
.origin .removing {
  text-decoration: line-through;
}
.origin > small:last-child {
  flex-basis: 100%;
}
</style>
