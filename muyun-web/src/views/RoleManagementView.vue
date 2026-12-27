<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { UiButton, UiEmpty, UiIcon, UiInput, UiModal, UiSpin } from '@muyun/vue-ui-antdv';
import {
  useExplorerSelectionVisibility,
  ManagementTabs,
  ManagementWorkspace,
  ManagementExplorerColumn,
  RecordExplorerPanel,
  RecordDetailPanel,
} from '@muyun/platform-components';
import RoleScopeTree from '../platform-admin-runtime/role/RoleScopeTree.vue';
import RoleAuthorizationView from './RoleAuthorizationView.vue';
import RoleSettingsFields from './RoleSettingsFields.vue';
import RoleGroupMemberSelector from './RoleGroupMemberSelector.vue';
import RolePermissionReview from './RolePermissionReview.vue';
import RolePermissionOverviewPanel from './RolePermissionOverviewPanel.vue';
import RoleMembersPanel from './RoleMembersPanel.vue';
import { useRoleManagement } from './useRoleManagement';

import type { RoleMembersTarget } from './roleMembersWorkspaceView';
import { useWorkspaceViewHost } from '../platform-admin-runtime/workspaceViewHost';
const props = defineProps<Partial<RoleMembersTarget>>();
const target =
  props.roleId && props.selectionKey && props.memberTenantId
    ? { roleId: props.roleId, selectionKey: props.selectionKey, memberTenantId: props.memberTenantId }
    : undefined;
const host = useWorkspaceViewHost();
const {
  t,
  client,
  selection,
  pendingScope,
  scopeContext,
  canSwitchScope,
  current,
  group,
  managed,
  shared,
  tab,
  tabs,
  filter,
  moduleFilters,
  changesLabel,
  sections,
  settings,
  groupCandidates,
  definition,
  draft,
  summary,
  reviewing,
  review,
  memberCount,
  permissionsTab,
  settingsDirty,
  memberDirty,
  memberBusy,
  membersRevision,
  missingRole,
  creating,
  error,
  roleError,
  loading,
  loadingRole,
  saving,
  busy,
  editable,
  may,
  canCreate,
  canCopy,
  canInspect,
  canMembers,
  isEnabled,
  compactList,
  applyScope,
  chooseRole,
  chooseTab,
  refresh,
  begin,
  create,
  savePermissions,
  saveSettings,
  lifecycle,
  reset,
  assignment,
} = useRoleManagement(target);
const filteredOut = computed(
  () => !!current.value && !sections.value.some((s) => s.items.some((role) => role.id === current.value?.id)),
);
function resumeCurrent() {
  filter.value = '';
  collapsed.value.clear();
  compactList.value = false;
}
const collapsed = ref(new Set<string>());
const roleList = ref<HTMLElement>();
watch(current, (role) => {
  if (!role) return;
  if (target && role.title) host?.setTitle(role.title);
  const section = sections.value.find((s) => s.items.some((item) => item.id === role.id));
  if (section) collapsed.value.delete(section.key);
});
useExplorerSelectionVisibility(roleList, () => (filteredOut.value ? undefined : current.value?.id));
const formTitle = computed(() =>
  creating.value?.mode === 'group'
    ? t('platform.role.new-group', '新建角色组')
    : creating.value?.mode === 'copy'
      ? t('platform.role.copy', '复制角色')
      : t('platform.role.new', '新建角色'),
);
const purpose = computed(() => {
  if (current.value?.systemPurpose === 'tenantAdmin')
    return t('platform.role.tenant-admin', '租户管理员的权限由系统身份提供。请在租户管理员设置中管理人选。');
  if (current.value?.systemPurpose === 'organizationAdmin')
    return t('platform.role.org-admin', '机构管理员的管理范围来自机构设置。请在机构中管理人选。');
  return t('platform.role.system-help', '这个角色由系统维护，只能查看。');
});
const countIncluded = computed(() => settings.value.memberRoleIds?.split(',').filter(Boolean).length ?? 0);
const subtitle = computed(() => {
  if (!current.value) return;
  return [
    target ? t('platform.role.members', '角色成员') : undefined,
    group.value ? t('platform.role.group', '角色组') : assignment(current.value),
    selection.value?.label,
    group.value
      ? t('platform.role.included-count', '包含 {count} 个角色', { count: countIncluded.value })
      : summary.value && !managed.value
        ? t('platform.role.grants', '{count} 项授权', { count: summary.value.granted })
        : undefined,
  ]
    .filter(Boolean)
    .join(' · ');
});
function collapse(key: string) {
  if (collapsed.value.has(key)) collapsed.value.delete(key);
  else collapsed.value.add(key);
}
</script>

<template>
  <div class="role-page">
    <ManagementWorkspace
      v-slot="{ compact }"
      class="role-layout"
      :explorer-count="target ? 0 : 1"
      compact-navigation
      :editing="busy"
    >
      <ManagementExplorerColumn v-if="!target" v-show="!compact || compactList || !current">
        <RecordExplorerPanel
          :title="t('platform.role.management', '角色管理')"
          :refresh-title="t('platform.role.reload', '刷新列表')"
          :refresh-disabled="busy"
          :searchable="false"
          @refresh="refresh"
        >
          <aside>
            <button
              v-if="canSwitchScope"
              class="scope"
              aria-haspopup="dialog"
              type="button"
              :disabled="busy"
              @click="pendingScope = selection"
            >
              <span>{{ t('platform.navigator.management-scope', '管理范围') }}</span
              ><strong>{{ selection?.label }}</strong
              ><UiIcon name="down" />
            </button>
            <div v-if="canCreate" class="create">
              <UiButton
                class="create-role"
                icon-name="plus"
                type="primary"
                :disabled="busy"
                @click="begin('standard')"
              >
                {{ t('platform.role.new', '新建角色') }}
              </UiButton>
              <UiButton class="create-role" :disabled="busy" @click="begin('group')">
                {{ t('platform.role.new-group', '新建角色组') }}
              </UiButton>
            </div>
            <UiInput
              v-model:value="filter"
              :aria-label="t('platform.role.search', '搜索角色名称或说明')"
              allow-clear
              type="search"
              :placeholder="t('platform.role.search', '搜索角色名称或说明')"
              @update:value="collapsed.clear()"
            />
            <small v-if="missingRole !== undefined" role="status">{{
              t('platform.role.target-missing', '列表中未找到目标角色，请刷新或重新选择。')
            }}</small>
            <div ref="roleList" class="list">
              <UiSpin v-if="loading" :tip="t('platform.role.loading', '正在加载角色')" />
              <UiButton v-else-if="error" @click="refresh">
                {{ t('platform.role.retry', '重新加载') }}
              </UiButton>
              <UiEmpty
                v-else-if="!sections.length"
                :description="
                  filter
                    ? t('platform.role.no-result', '没有匹配的角色')
                    : t('platform.role.no-roles', '当前管理范围还没有角色')
                "
              />
              <section v-for="item in sections" :key="item.key">
                <button
                  type="button"
                  class="list-group"
                  :aria-expanded="!collapsed.has(item.key)"
                  @click="collapse(item.key)"
                >
                  <UiIcon :name="collapsed.has(item.key) ? 'right' : 'down'" />{{ item.label }}
                  <span>{{ item.items.length }}</span>
                </button>
                <div v-show="!collapsed.has(item.key)">
                  <button
                    v-for="role in item.items"
                    :key="role.id"
                    type="button"
                    class="role-row"
                    :data-role-id="role.id"
                    :disabled="busy"
                    :aria-current="role.id === current?.id"
                    @click="chooseRole(role)"
                  >
                    <UiIcon
                      :name="
                        role.systemManaged
                          ? 'lock'
                          : role.roleKind === 'group'
                            ? 'app'
                            : role.assignmentType === 'account'
                              ? 'user'
                              : 'safety'
                      "
                    />
                    <span>{{ role.title }}</span
                    ><small v-if="role.enabled === false">{{ t('platform.role.inactive', '已停用') }}</small>
                    <UiIcon v-else-if="current?.id === role.id" name="right" />
                  </button>
                </div>
              </section>
            </div>
          </aside>
        </RecordExplorerPanel>
      </ManagementExplorerColumn>
      <article v-if="current" v-show="!filteredOut && (target || !compact || !compactList)">
        <RecordDetailPanel :title="current.title ?? ''" :subtitle="subtitle">
          <template v-if="compact && !target" #title-prefix>
            <UiButton
              type="text"
              icon-name="left"
              icon-only
              :aria-label="t('platform.role.back', '角色列表')"
              :disabled="busy"
              @click="compactList = true"
            />
          </template>
          <template v-if="managed || !isEnabled" #status>
            <span v-if="managed" class="badge">{{ t('platform.role.managed', '系统维护') }}</span>
            <span v-if="!isEnabled" class="badge">{{ t('platform.role.inactive', '已停用') }}</span>
          </template>
          <template v-if="target" #actions>
            <UiButton
              icon-name="reload"
              icon-only
              :aria-label="t('platform.role.reload', '刷新列表')"
              :disabled="busy"
              @click="refresh"
            />
          </template>
          <template v-else-if="canCopy" #actions>
            <UiButton class="copy-role" :disabled="busy" @click="begin('copy')">
              {{ t('platform.role.copy', '复制角色') }}
            </UiButton>
          </template>
          <div class="role-content">
            <p v-if="shared" class="callout">
              <strong>{{
                t('platform.role.maintainer', '维护方 · {owner}', {
                  owner: current.ownerTitle || t('platform.organization.admin', '租户管理员'),
                })
              }}</strong>
              ·
              {{
                t(
                  'platform.role.shared-use',
                  '公共角色由上级维护。可直接分配给任职，或复制为本机构独立维护的私有角色。',
                )
              }}
            </p>
            <p v-else-if="managed" class="callout">{{ purpose }}</p>
            <p v-else-if="!isEnabled && !target" class="callout">
              {{ t('platform.role.disabled-help', '此角色已停用。重新启用后可以配置权限和成员。') }}
            </p>
            <UiSpin v-if="loadingRole" :tip="t('platform.role.loading', '正在加载角色')" />
            <div v-else-if="roleError" class="center">
              <UiButton @click="refresh">{{ t('platform.role.retry', '重新加载') }}</UiButton>
            </div>
            <div v-else-if="target && !canMembers" class="center">
              <UiEmpty :description="t('platform.role.unavailable-members', '当前无法查看此角色的成员。')" />
            </div>
            <template v-else>
              <ManagementTabs
                v-if="!target"
                class="role-tabs"
                :tabs="tabs"
                :active-key="tab"
                :label="t('platform.role.management', '角色管理')"
                :disabled="busy"
                @update:active-key="chooseTab"
              />
              <RoleAuthorizationView
                v-if="permissionsTab && draft && summary"
                :key="current.id"
                v-model:keyword="moduleFilters.keyword"
                v-model:application="moduleFilters.application"
                v-model:filter="moduleFilters.filter"
                class="body"
                :draft="draft"
                :restricted-at="definition?.restrictedAt"
                :summary="summary"
                :client="client"
                :disabled="!editable"
                :tab="tab === 'scopes' ? 'scopes' : 'permissions'"
              />
              <RoleMembersPanel
                v-else-if="tab === 'members'"
                :key="current.id + ':' + membersRevision"
                class="body"
                :client="client"
                :role="current"
                :readonly="managed"
                :can-inspect="canInspect"
                :definition="definition"
                :fixed-tenant-id="target?.memberTenantId"
                @busy="memberBusy = $event"
                @dirty="memberDirty = $event"
              />
              <div v-else class="form-body body">
                <template v-if="tab === 'group'">
                  <p>
                    {{
                      t(
                        'platform.role.group-help',
                        '角色组按任职分配，组合多个普通角色。每个角色保留自己的数据范围。',
                      )
                    }}
                  </p>
                  <RoleGroupMemberSelector
                    :value="settings.memberRoleIds"
                    :current-role-id="current.id"
                    :candidates="groupCandidates"
                    :disabled="!editable || !may('update')"
                    @update:value="settings.memberRoleIds = $event ?? ''"
                  />
                  <p v-if="!groupCandidates.length">
                    {{
                      t(
                        'platform.role.no-group-candidates',
                        '当前没有可选的任职角色，请先创建普通角色并按任职分配。',
                      )
                    }}
                  </p>
                </template>
                <RolePermissionOverviewPanel
                  v-else-if="tab === 'overview' && definition"
                  :roles="definition.memberPermissions"
                  :restricted-at="definition.restrictedAt"
                  :modules="definition.modules"
                />
                <template v-else-if="tab === 'settings'">
                  <RoleSettingsFields
                    v-model:record="settings"
                    :scope="selection?.label"
                    :shared="shared"
                    :candidates="groupCandidates"
                    :disabled="!editable || !may('update')"
                  />
                  <div v-if="!managed && !shared && !target" class="lifecycle">
                    <UiButton
                      v-if="isEnabled && may('disable')"
                      :disabled="busy"
                      @click="lifecycle('disable')"
                    >
                      {{ t('platform.role.disable', '停用角色') }}
                    </UiButton>
                    <UiButton
                      v-else-if="!isEnabled && may('enable')"
                      :disabled="busy"
                      @click="lifecycle('enable')"
                    >
                      {{ t('platform.role.enable', '启用角色') }}
                    </UiButton>
                    <UiButton v-if="may('delete')" danger :disabled="busy" @click="lifecycle('delete')">
                      {{ t('platform.role.remove', '删除角色') }}
                    </UiButton>
                  </div>
                </template>
              </div>
              <footer v-if="permissionsTab && summary && !managed">
                <p aria-live="polite">
                  <span v-if="summary.invalid.length || summary.incomplete" class="problem">{{
                    t('platform.role.fix-scope', '请先在数据范围中补齐缺失的设置。')
                  }}</span>
                  <span v-else-if="summary.dirty">{{ changesLabel(summary) }}</span>
                  <span v-else>{{ t('platform.role.shared-draft', '功能权限与数据范围一起保存') }}</span>
                </p>
                <UiButton :disabled="!editable || !summary.dirty" @click="reset">
                  {{ t('platform.role.reset', '撤销修改') }}
                </UiButton>
                <UiButton
                  type="primary"
                  icon-name="save"
                  :disabled="!editable || !summary.dirty || summary.incomplete || !!summary.invalid.length"
                  @click="review"
                >
                  {{ t('platform.role.review-save', '核对并保存') }}
                </UiButton>
              </footer>
              <footer
                v-else-if="(tab === 'settings' || tab === 'group') && !managed && !shared && may('update')"
              >
                <p>{{ settingsDirty ? t('platform.role.unsaved', '有未保存的修改') : '' }}</p>
                <UiButton :disabled="!editable || !settingsDirty" @click="reset">
                  {{ t('platform.role.reset', '撤销修改') }}
                </UiButton>
                <UiButton
                  type="primary"
                  icon-name="save"
                  :loading="saving"
                  :disabled="!editable || !settingsDirty || !settings.title?.trim()"
                  @click="saveSettings"
                >
                  {{ t('platform.role.save', '保存') }}
                </UiButton>
              </footer>
            </template>
          </div>
        </RecordDetailPanel>
      </article>
      <div v-else-if="target" class="center">
        <UiSpin v-if="loading" :tip="t('platform.role.loading', '正在加载角色')" />
        <template v-else>
          <UiEmpty
            v-if="!error"
            :description="t('platform.role.target-missing', '列表中未找到目标角色，请刷新或重新选择。')"
          />
          <UiButton @click="refresh">{{ t('platform.role.retry', '重新加载') }}</UiButton>
        </template>
      </div>
      <div v-else-if="!compact" class="center">
        <UiEmpty v-if="!loading" :description="t('platform.role.select', '选择或新建一个角色')" />
      </div>
      <div v-if="current && filteredOut && (!compact || !compactList)" class="center outside-filter">
        <p>
          {{
            t(
              'platform.role.outside-filter',
              '当前角色「{name}」不在搜索结果中。请选择其他角色，或清除搜索继续配置。',
              { name: current.title },
            )
          }}
        </p>
        <UiButton @click="resumeCurrent">{{ t('platform.role.resume', '清除搜索并继续配置') }}</UiButton>
      </div>
    </ManagementWorkspace>
    <UiModal
      v-if="pendingScope"
      open
      :title="t('platform.role.switch-scope', '切换管理范围')"
      :width="440"
      :confirm-disabled="pendingScope.key === selection?.key"
      @cancel="pendingScope = undefined"
      @confirm="applyScope"
    >
      <div class="scope-tree"><RoleScopeTree :context="scopeContext" /></div>
    </UiModal>
    <UiModal
      v-if="creating"
      open
      :title="formTitle"
      scroll-content
      :width="520"
      :closable="!saving"
      :confirm-disabled="!creating.record.title?.trim()"
      :confirm-loading="saving"
      :confirm-text="
        creating.mode === 'copy'
          ? t('platform.role.copy', '复制角色')
          : t('platform.role.continue', '创建并配置')
      "
      @confirm="create"
      @cancel="creating = undefined"
    >
      <RoleSettingsFields
        v-model:record="creating.record"
        :mode="creating.mode"
        :shared-copy="shared"
        :disabled="saving"
        :scope="selection?.label"
        :candidates="groupCandidates"
      />
    </UiModal>
    <RolePermissionReview
      v-if="reviewing && draft && summary"
      :draft="draft"
      :summary="summary"
      :title="current?.title"
      :member-count="memberCount"
      :platform="current?.ownerScopeType === 'platform'"
      :saving="saving"
      @cancel="reviewing = false"
      @save="savePermissions"
    />
  </div>
</template>
<style scoped>
.role-page {
  container: role-page / inline-size;
  height: 100%;
  min-height: 0;
  color: var(--muyun-text);
  font-size: 14px;
}
.role-layout {
  height: 100%;
}
aside,
article,
.role-content {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.role-content {
  height: 100%;
}
aside {
  gap: 12px;
}
.scope,
.create,
.list-group,
.role-row,
footer,
.lifecycle {
  display: flex;
  align-items: center;
  gap: 8px;
}
p {
  margin: 0;
}
:is(.role-row, .list-group, .scope) {
  font: inherit;
  color: inherit;
  border: 0;
  background: transparent;
  cursor: pointer;
}
:is(.role-row, .list-group, .scope):disabled {
  cursor: default;
}
.scope {
  padding: 9px 10px;
  border: 1px solid var(--muyun-border);
  border-radius: 6px;
  background: var(--muyun-surface);
  font-size: 13px;
  text-align: start;
}
.scope span,
.list-group,
.form-body p,
footer p {
  color: var(--muyun-text-muted);
}
.scope strong {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-weight: 500;
}
.create {
  display: grid;
  grid-template-columns: 1fr 1fr;
}
.create > .create-role {
  padding-inline: 6px;
  white-space: normal;
  height: auto;
  min-height: 34px;
  line-height: 1.3;
}
.list {
  flex: 1;
  overflow: auto;
  min-height: 0;
  padding-bottom: 18px;
}
button.list-group,
.role-row {
  width: 100%;
  text-align: start;
  border-radius: 6px;
  padding: 10px;
  line-height: 1.5;
}
button.list-group {
  color: var(--muyun-text-muted);
  font-size: 12px;
  font-weight: 600;
  padding-top: 16px;
}
.list-group > span:last-child {
  margin-inline-start: auto;
}
.role-row span:nth-child(2) {
  flex: 1;
  overflow-wrap: anywhere;
}
.role-row small {
  color: var(--muyun-text-muted);
}
.role-row:hover,
.scope:hover {
  background: var(--muyun-hover);
}
.role-row[aria-current='true'] {
  background: var(--muyun-selected);
  color: var(--muyun-primary);
  font-weight: 600;
}
.badge {
  font-size: 12px;
  border-radius: 4px;
  padding: 3px 8px;
  background: var(--muyun-page-bg);
}
.callout {
  padding: 10px 12px;
  margin-top: 12px;
  background: var(--muyun-page-bg);
  border-radius: 6px;
  line-height: 1.6;
}
.role-tabs {
  flex-shrink: 0;
}
.body,
.center {
  min-height: 0;
  min-width: 0;
  flex: 1;
}
.center {
  display: grid;
  place-items: center;
}
.outside-filter {
  align-content: center;
  gap: 12px;
  padding: 16px;
  text-align: center;
  overflow-wrap: anywhere;
  color: var(--muyun-text-muted);
}
.form-body {
  padding-block: 12px;
  overflow: auto;
}
.form-body p {
  margin: 10px 0 18px;
  line-height: 1.6;
}
.lifecycle {
  padding-top: 16px;
  border-top: 1px solid var(--muyun-border);
  margin-top: 20px;
}
footer {
  padding-top: 12px;
  border-top: 1px solid var(--muyun-border);
  flex-wrap: wrap;
  justify-content: flex-end;
}
footer p {
  flex: 1;
  font-size: 13px;
}
.problem {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
}
.scope-tree {
  height: min(460px, 58vh);
  display: grid;
  grid-template-rows: minmax(0, 1fr);
}
@container role-page (max-width: 560px) {
  footer p {
    flex-basis: 100%;
  }
}
</style>
