<script setup lang="ts">
import { computed, onActivated, onDeactivated, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { useLanguageContext } from '@muyun/web-core';
import { handlePlatformActionSuccess, presentPlatformError } from '@muyun/platform-components';
import { confirmAction, UiButton, UiInput, UiEmpty, UiSelect, UiSpin } from '@muyun/vue-ui-antdv';
import type { Role, RolePermissionWorkspace, RoleAssignment, RoleMemberSubject } from '@muyun/web-contracts';
import type { createRoleGrantClient } from './roleGrantClient';
import { rolePresentation } from './rolePresentation';
import { useMembershipNavigation } from './roleMembersWorkspaceView';
import RoleGrantEditor from './RoleGrantEditor.vue';
import RoleGrantValidity from './RoleGrantValidity.vue';
import { useRoleGrantDraft } from './useRoleGrantDraft';
import { direct, membershipLabels, removal, selectedAssignment, verificationAction } from './roleMembership';
import { usePermissionInspection } from './permissionQueryWorkspaceView';
import RoleTenantPicker from './RoleTenantPicker.vue';
import RoleMemberPicker from './RoleMemberPicker.vue';

const props = defineProps<{
  role: Role & { id: string };
  client: ReturnType<typeof createRoleGrantClient>;
  readonly: boolean;
  canInspect?: boolean;
  definition?: RolePermissionWorkspace;
  fixedTenantId?: string;
}>();
const emit = defineEmits<{ dirty: [value: boolean]; busy: [value: boolean] }>();
const language = useLanguageContext();
const t = language.t;
const { job, person, source, assignmentCounts } = membershipLabels(language);
const { inspect, canNavigate } = usePermissionInspection();
const { personPage } = useMembershipNavigation();
const { actionTitle } = rolePresentation(language);
const affected = shallowRef<{ value: string; label: string }[]>([]);
const verifyUser = ref('');
const verifyAction = computed(() => verificationAction(props.definition));
const type = computed(() => props.role.assignmentType ?? 'employment');
const platform = computed(() => props.role.ownerScopeType === 'platform');
const shared = computed(() => !platform.value || props.role.sharePolicy === 'platform');
const tenantId = ref(platform.value ? props.fixedTenantId : undefined);
const ready = computed(() => shared.value && (!platform.value || !!tenantId.value));
const items = shallowRef<RoleAssignment[]>([]);
const pending = ref<RoleMemberSubject[]>([]);
const removed = ref(new Set<string>());
const keyword = ref('');
const filter = ref('all');
const loading = ref(false);
const failed = ref(false);
const picking = ref(false);
const saving = ref(false);
let revision = 0;

const additions = computed<RoleAssignment[]>(() =>
  pending.value.map((subject) => ({
    subject,
    roleId: props.role.id,
    roleTitle: props.role.title ?? '',
    roleKind: props.role.roleKind ?? 'standard',
    grantId: '',
    type: type.value,
    source: 'manual',
    systemManaged: false,
  })),
);
const assigned = computed(
  () => new Set([...items.value.filter(direct), ...additions.value].map((item) => item.subject.id)),
);
const grants = useRoleGrantDraft(
  () => items.value,
  () => type.value,
);
const { editing } = grants;
const submission = computed(() =>
  [...additions.value, ...items.value.filter(direct)].flatMap((row) => {
    const change = removed.value.has(row.grantId)
      ? removal(row)
      : selectedAssignment(row.roleId, row.subject.id, row, grants.draft(row.roleId, row.subject.id));
    if (!change) return [];
    if (type.value === 'employment' && row.subject.userId) change.expectedUserId = row.subject.userId;
    return [{ row, change }];
  }),
);
const updated = computed(() => submission.value.filter((item) => item.change.updateGrantId).length);
const dirty = computed(() => submission.value.length > 0);
function subjectName(row: RoleAssignment) {
  return [person(row.subject), row.type === 'employment' ? job(row.subject) : ''].filter(Boolean).join(' · ');
}
const busy = computed(() => loading.value || saving.value);
const filters = computed(() => [
  { label: t('platform.role.all-members', '所有来源'), value: 'all' },
  { label: t('platform.role.direct', '直接分配'), value: 'direct' },
  { label: t('platform.role.from-group', '角色组继承'), value: 'group' },
  { label: t('platform.role.directory', '目录同步'), value: 'directory' },
  { label: t('platform.role.managed', '系统维护'), value: 'managed' },
]);
// A roster belongs to one tenant, role and assignment type. One employee can have several subjects.
const groups = computed(() => {
  const subjects = new Map<string, RoleAssignment[]>();
  for (const row of [...additions.value, ...items.value]) {
    const id = row.subject.id;
    const existing = subjects.get(id);
    if (existing) existing.push(row);
    else subjects.set(id, [row]);
  }
  return Array.from(subjects.values(), (rows) => ({ subject: rows[0]!.subject, rows }));
});
const retained = computed(() => {
  const sources = new Map<string, string>();
  if (!removed.value.size) return sources;
  for (const { subject, rows } of groups.value) {
    if (!rows.some((r) => removed.value.has(r.grantId))) continue;
    const remaining = rows.filter((r) => !removed.value.has(r.grantId) && !grants.expired(r));
    if (remaining.length)
      sources.set(
        subject.id,
        t('platform.role.retained-sources', '保留来源 {sources}', {
          sources: remaining.map((r) => source(r)).join(' / '),
        }),
      );
  }
  return sources;
});
const visible = computed(() => {
  const q = keyword.value.trim().toLocaleLowerCase();
  return groups.value.flatMap(({ subject, rows }) => {
    const matchesPerson =
      !q || [person(subject), job(subject), subject.employeeNo].join(' ').toLocaleLowerCase().includes(q);
    const matches = rows.filter(
      (row) =>
        (filter.value !== 'direct' || direct(row)) &&
        (filter.value !== 'group' || !!row.groupId) &&
        (filter.value !== 'directory' || row.source === 'directory') &&
        (filter.value !== 'managed' || row.systemManaged) &&
        (matchesPerson || row.groupTitle?.toLocaleLowerCase().includes(q)),
    );
    if (!matches.length) return [];
    const removing = matches.some((r) => removed.value.has(r.grantId));
    return [
      {
        subject,
        matches,
        removing,
        hiddenSources: matches.length !== rows.length,
        detail: personPage(subject, type.value, tenantId.value || props.role.tenantId),
      },
    ];
  });
});
const count = computed(() => {
  const totals = {
    count: visible.value.length,
    grants: visible.value.reduce((n, m) => n + m.matches.length, 0),
  };
  return type.value === 'account'
    ? t('platform.role.account-count', '{count} 个账号 · {grants} 条分配', totals)
    : t('platform.role.job-count', '{count} 个任职 · {grants} 条分配', totals);
});
function reset() {
  grants.reset();
  pending.value = [];
  removed.value.clear();
}
function remove(row: RoleAssignment) {
  grants.forget(row.roleId, row.subject.id);
  if (!row.grantId) pending.value = pending.value.filter((s) => s.id !== row.subject.id);
  else if (removed.value.has(row.grantId)) removed.value.delete(row.grantId);
  else removed.value.add(row.grantId);
}
function add(subjects: RoleMemberSubject[]) {
  pending.value.push(...subjects);
  picking.value = false;
  keyword.value = '';
  filter.value = 'all';
}
async function load() {
  const request = ++revision;
  items.value = [];
  failed.value = false;
  reset();
  if (!ready.value) return;
  loading.value = true;
  try {
    const response = await props.client.members(props.role.id, type.value, tenantId.value);
    if (request === revision) items.value = response;
  } catch (cause) {
    if (request !== revision) return;
    failed.value = true;
    presentPlatformError(cause, { language, source: 'role-members', phase: 'load' });
  } finally {
    if (request === revision) loading.value = false;
  }
}
async function save() {
  if (!dirty.value || props.readonly || busy.value || props.role.version == null || !ready.value) return;
  const request = revision;
  const version = props.role.version;
  const accounts = new Map<string, string>();
  const edits = submission.value;
  for (const {
    row: { subject },
  } of edits) {
    if (subject.userId) accounts.set(subject.userId, person(subject));
  }
  const changes = edits.map((entry) => entry.change);
  if (!grants.validate(changes)) return;
  const review = grants.review(changes, props.role.title ?? '');
  if (
    !(await confirmAction(
      {
        title: t('platform.role.save-members', '保存成员变更'),
        content: review.content,
        details: {
          title: review.title,
          expanded: review.expanded,
          lines: edits.map(({ row, change }) =>
            [
              grants.verb(change),
              subjectName(row),
              grants.details(change),
              change.removeGrantId ? retained.value.get(row.subject.id) : '',
            ]
              .filter(Boolean)
              .join(' · '),
          ),
        },
        okText: t('platform.role.save', '保存'),
      },
      language,
    ))
  )
    return;
  if (
    request !== revision ||
    props.readonly ||
    busy.value ||
    version !== props.role.version ||
    edits !== submission.value ||
    !grants.validate(changes)
  )
    return;
  saving.value = true;
  try {
    const receipt = await props.client.saveMembers(
      props.role.id,
      type.value,
      version,
      changes,
      tenantId.value,
    );
    await handlePlatformActionSuccess(receipt, {
      language,
      source: 'role-members',
      phase: 'action',
      fallbackMessage: t('platform.role.members-saved', '角色成员已保存'),
    });
    if (request !== revision) return;
    const changed = typeof receipt === 'number' ? receipt : receipt.data;
    affected.value =
      changed === changes.length ? [...accounts].map(([value, label]) => ({ value, label })) : [];
    verifyUser.value = affected.value[0]?.value ?? '';
    await load();
  } catch (cause) {
    presentPlatformError(cause, { language, source: 'role-members', phase: 'action' });
  } finally {
    saving.value = false;
  }
}
watch(dirty, (value) => emit('dirty', value), { flush: 'sync' });
watch(busy, (value) => emit('busy', value), { flush: 'sync' });
watch(
  [tenantId, () => props.role.id, () => props.role.tenantId, type],
  () => {
    affected.value = [];
    verifyUser.value = '';
    void load();
  },
  { immediate: true },
);
let returning = false;
onDeactivated(() => {
  returning = true;
});
onActivated(() => {
  if (returning && !dirty.value && !busy.value) void load();
  returning = false;
});
onBeforeUnmount(() => {
  revision++;
  emit('busy', false);
  emit('dirty', false);
});
</script>
<template>
  <section class="members">
    <div v-if="!shared" class="empty">
      <UiEmpty
        :description="
          t(
            'platform.role.private-platform',
            '平台私有角色不能分配给租户成员。请先在基本设置中调整角色可用范围。',
          )
        "
      />
    </div>
    <div v-else-if="platform" class="target">
      <span>{{ t('platform.role.tenant', '目标租户') }}</span>
      <RoleTenantPicker v-model:value="tenantId" :disabled="busy || dirty || !!fixedTenantId" />
      <small v-if="dirty">{{ t('platform.role.save-first', '请先保存或撤销修改，再切换租户。') }}</small>
    </div>
    <template v-if="ready">
      <div class="tools">
        <UiInput
          v-model:value="keyword"
          allow-clear
          type="search"
          :placeholder="t('platform.role.find-member', '搜索成员、工号或岗位')"
        />
        <UiSelect
          class="source-filter"
          :value="filter"
          :options="filters"
          :allow-clear="false"
          :aria-label="t('platform.role.filter-source', '筛选授权来源')"
          @update:value="filter = String($event)"
        />
        <UiButton
          v-if="!readonly"
          type="primary"
          icon-name="plus"
          :disabled="busy || failed"
          @click="picking = true"
        >
          {{ t('platform.role.add-member', '添加成员') }}
        </UiButton>
      </div>
      <div v-if="canInspect && canNavigate && affected.length && !dirty" class="verification" role="status">
        <UiSelect
          v-if="affected.length > 1"
          v-model:value="verifyUser"
          :options="affected"
          :allow-clear="false"
          :aria-label="t('platform.role.changed-account', '本次变更的账号')"
        />
        <span v-else>{{ affected[0]?.label }}</span>
        <UiButton
          type="link"
          size="small"
          icon-name="search"
          :disabled="busy || !verifyUser"
          @click="inspect(verifyUser, tenantId || role.tenantId, verifyAction)"
        >
          {{
            verifyAction
              ? t('platform.role.verify-action', '验证「{action}」权限', {
                  action: actionTitle(verifyAction),
                })
              : t('platform.role.verify', '验证权限')
          }}
        </UiButton>
      </div>
      <div class="list">
        <UiSpin v-if="loading" :tip="t('platform.role.loading-members', '正在读取成员')" />
        <UiButton v-else-if="failed" @click="load">{{ t('platform.role.retry', '重新加载') }}</UiButton>
        <UiEmpty
          v-else-if="!visible.length"
          :description="t('platform.role.no-members', '没有符合条件的成员')"
        />
        <div
          v-for="{ subject, matches, removing, hiddenSources, detail } in visible"
          :key="subject.id"
          class="row"
          :class="{ removed: removing && !retained.has(subject.id) }"
        >
          <div class="identity">
            <strong>{{ person(subject) }}</strong>
            <small v-if="type === 'employment'">{{ job(subject) }}</small>
            <small v-if="!subject.active">{{
              t('platform.role.inactive-member', '该账号或任职已不可用')
            }}</small>
          </div>
          <div class="sources">
            <div v-for="row in matches" :key="row.grantId" class="origin">
              <span :class="{ pending: !row.grantId, removing: removed.has(row.grantId) }">{{
                !row.grantId
                  ? t('platform.role.pending-add', '待添加')
                  : removed.has(row.grantId)
                    ? t('platform.role.pending-remove', '待移除')
                    : direct(row) && grants.draft(row.roleId, row.subject.id)
                      ? t('platform.role.pending-update', '待调整')
                      : source(row)
              }}</span>
              <RoleGrantValidity
                v-if="direct(row) && !removed.has(row.grantId) && !readonly && subject.active"
                :terms="grants.period(row.roleId, subject.id)"
                :changed="!!grants.draft(row.roleId, subject.id)"
                :editable="subjectName(row)"
                :disabled="busy"
                @edit="grants.edit(row.roleId, subject.id, [role.title, subjectName(row)].join(' · '))"
              />
              <RoleGrantValidity v-else :terms="row" :expired="grants.expired(row)" />
              <UiButton
                v-if="direct(row) && !readonly"
                type="text"
                size="small"
                :danger="!!row.grantId && !removed.has(row.grantId)"
                :disabled="busy"
                @click="remove(row)"
              >
                {{
                  !row.grantId || removed.has(row.grantId)
                    ? t('platform.role.undo', '撤销')
                    : t('platform.role.detach', '移除')
                }}
              </UiButton>
            </div>
            <small v-if="removing && hiddenSources && retained.has(subject.id)">{{
              retained.get(subject.id)
            }}</small>
          </div>
          <div class="member-links">
            <UiButton v-if="detail" type="link" size="small" :disabled="busy" @click="detail.open">
              {{ detail.title }}
            </UiButton>
            <UiButton
              v-if="canInspect && canNavigate && subject.userId"
              type="link"
              size="small"
              :disabled="busy"
              @click="inspect(subject.userId, tenantId || role.tenantId)"
            >
              {{
                dirty
                  ? t('platform.role.saved-lookup', '查询已生效权限')
                  : t('platform.role.inspection', '权限查询')
              }}
            </UiButton>
          </div>
        </div>
      </div>
      <footer v-if="!failed && !loading">
        <span>{{ dirty ? assignmentCounts(pending.length, removed.size, updated) : count }}</span>
        <UiButton v-if="!readonly" :disabled="!dirty || busy" @click="reset">
          {{ t('platform.role.reset', '撤销修改') }}
        </UiButton>
        <UiButton v-if="!readonly" type="primary" :loading="saving" :disabled="!dirty || busy" @click="save">
          {{ t('platform.role.save-members', '保存成员变更') }}
        </UiButton>
      </footer>
    </template>
    <div v-else-if="shared" class="empty">
      <UiEmpty :description="t('platform.role.choose-target', '请选择要管理成员的租户。')" />
    </div>
    <RoleGrantEditor v-if="editing" :edit="editing" @apply="grants.apply" @cancel="editing = undefined" />
    <RoleMemberPicker
      v-if="picking"
      :client="client"
      :role-id="role.id"
      :type="type"
      :target-tenant-id="tenantId"
      :assigned="assigned"
      @cancel="picking = false"
      @add="add"
    />
  </section>
</template>
<style scoped>
.members {
  display: flex;
  flex-direction: column;
  container: members / inline-size;
}
.verification,
.member-links,
.tools,
.target,
.sources,
.origin,
footer {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.tools,
.target,
footer {
  padding: 12px 0;
}
.verification {
  padding: 6px 10px;
  background: var(--muyun-hover-subtle);
  border-radius: 6px;
  overflow-wrap: anywhere;
}
.verification :deep(.ant-select) {
  min-width: 160px;
  max-width: 100%;
}
.member-links {
  gap: 2px;
}
.tools > :first-child {
  flex: 1 1 160px;
  max-width: 360px;
  min-width: 0;
}
.tools :deep(.source-filter) {
  min-width: 125px;
}
.tools button {
  margin-inline-start: auto;
}
.target {
  background: var(--muyun-hover-subtle);
}
.target > :nth-child(2) {
  flex: 1;
  max-width: 320px;
}
.list {
  flex: 1;
  min-height: 0;
  overflow: auto;
}
.empty {
  flex: 1;
  display: grid;
  place-items: center;
}
.row {
  display: grid;
  grid-template-columns: minmax(160px, 1fr) minmax(0, 2fr) auto;
  align-items: center;
  gap: 6px 16px;
  padding: 12px 0;
  border-top: 1px solid var(--muyun-border);
  font-size: 14px;
  overflow-wrap: anywhere;
}
.identity {
  display: grid;
  gap: 4px;
}
.sources {
  gap: 6px 0;
}
.origin {
  gap: 2px;
}
.origin + .origin {
  margin-inline-start: 12px;
  padding-inline-start: 12px;
  border-inline-start: 1px solid var(--muyun-border);
}
.sources > small {
  flex-basis: 100%;
}
.sources,
small,
footer span {
  color: var(--muyun-text-muted);
  font-size: 13px;
}
.removed .identity {
  text-decoration: line-through;
  color: var(--muyun-text-muted);
}
.pending {
  color: var(--muyun-primary);
}
.removing {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
}
footer {
  border-top: 1px solid var(--muyun-border);
  justify-content: end;
}
footer span {
  flex: 1;
}
@container members (max-width:510px) {
  .tools,
  .target,
  .row,
  footer {
    padding: 12px 0;
  }
  .tools > :first-child,
  footer span {
    flex-basis: 100%;
    max-width: none;
  }
  .row {
    grid-template-columns: 1fr;
    justify-items: start;
  }
  .sources {
    flex-direction: column;
    align-items: start;
  }
  .origin + .origin {
    margin: 0;
    padding: 0;
    border: 0;
  }
}
</style>
