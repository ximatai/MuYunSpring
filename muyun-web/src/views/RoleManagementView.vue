<script setup lang="ts">
import { computed, ref } from 'vue';
import { UiButton, UiEmpty, UiIcon, UiInput, UiModal, UiSpin } from '@muyun/vue-ui-antdv';
import RoleScopeTree from '../platform-admin-runtime/role/RoleScopeTree.vue';
import RoleAuthorizationView from './RoleAuthorizationView.vue';
import RoleSettingsFields from './RoleSettingsFields.vue';
import RoleGroupMemberSelector from './RoleGroupMemberSelector.vue';
import RolePermissionReview from './RolePermissionReview.vue';
import RolePermissionOverviewPanel from './RolePermissionOverviewPanel.vue';
import RoleMembersPanel from './RoleMembersPanel.vue';
import { useRoleManagement } from './useRoleManagement';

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
} = useRoleManagement();
const filteredOut = computed(
  () => !!current.value && !sections.value.some((s) => s.items.some((role) => role.id === current.value?.id)),
);
function resumeCurrent() {
  filter.value = '';
  collapsed.value.clear();
  compactList.value = false;
}
const collapsed = ref(new Set<string>());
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
function collapse(key: string) {
  if (collapsed.value.has(key)) collapsed.value.delete(key);
  else collapsed.value.add(key);
}
</script>

<template>
  <main class="role-page" :class="{ 'show-list': compactList }">
    <div class="role-layout">
      <aside>
        <header>
          <h2>{{ t('platform.role.management', '角色管理') }}</h2>
          <UiButton
            icon-name="reload"
            type="text"
            icon-only
            :disabled="busy"
            :title="t('platform.role.reload', '刷新列表')"
            @click="refresh"
          />
        </header>
        <button
          v-if="canSwitchScope"
          class="scope"
          type="button"
          :disabled="busy"
          @click="pendingScope = selection"
        >
          <span>{{ t('platform.navigator.management-scope', '管理范围') }}</span
          ><strong>{{ selection?.label }}</strong
          ><UiIcon name="down" />
        </button>
        <div v-if="canCreate" class="create">
          <UiButton icon-name="plus" type="primary" :disabled="busy" @click="begin('standard')">
            {{ t('platform.role.new', '新建角色') }}
          </UiButton>
          <UiButton :disabled="busy" @click="begin('group')">
            {{ t('platform.role.new-group', '新建角色组') }}
          </UiButton>
        </div>
        <UiInput
          v-model:value="filter"
          allow-clear
          type="search"
          :placeholder="t('platform.role.search', '搜索角色名称或说明')"
          @update:value="collapsed.clear()"
        />
        <div class="list">
          <UiSpin v-if="loading" :tip="t('platform.role.loading', '正在加载角色')" />
          <UiButton v-else-if="error" @click="refresh">{{ t('platform.role.retry', '重新加载') }}</UiButton>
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
      <article v-if="current" v-show="!filteredOut">
        <div class="role-heading">
          <UiButton class="go-back" type="text" icon-name="left" :disabled="busy" @click="compactList = true">
            {{ t('platform.role.back', '角色列表') }}
          </UiButton>
          <div class="headline">
            <h2>{{ current.title }}</h2>
            <span v-if="managed" class="badge">{{ t('platform.role.managed', '系统维护') }}</span>
            <span v-if="!isEnabled" class="badge">{{ t('platform.role.inactive', '已停用') }}</span>
            <UiButton v-if="canCopy" class="copy-role" :disabled="!editable" @click="begin('copy')">
              {{ t('platform.role.copy', '复制角色') }}
            </UiButton>
          </div>
          <div class="meta">
            <span>{{ group ? t('platform.role.group', '角色组') : assignment(current) }}</span>
            <span>{{ selection?.label }}</span>
            <span v-if="group">{{
              t('platform.role.included-count', '包含 {count} 个角色', { count: countIncluded })
            }}</span>
            <span v-if="summary && !managed">{{
              t('platform.role.grants', '{count} 项授权', { count: summary.granted })
            }}</span>
          </div>
          <p v-if="managed" class="callout">{{ purpose }}</p>
          <p v-else-if="!isEnabled" class="callout">
            {{ t('platform.role.disabled-help', '此角色已停用。重新启用后可以配置权限和成员。') }}
          </p>
        </div>
        <UiSpin v-if="loadingRole" :tip="t('platform.role.loading', '正在加载角色')" />
        <div v-else-if="roleError" class="center">
          <UiButton @click="refresh">{{ t('platform.role.retry', '重新加载') }}</UiButton>
        </div>
        <template v-else>
          <nav :aria-label="t('platform.role.management', '角色管理')">
            <button
              v-for="item in tabs"
              :key="item.key"
              type="button"
              :aria-current="item.key === tab ? 'page' : undefined"
              :disabled="busy"
              @click="chooseTab(item.key)"
            >
              {{ item.title }}
            </button>
          </nav>
          <RoleAuthorizationView
            v-if="permissionsTab && draft && summary"
            :key="current.id"
            v-model:keyword="moduleFilters.keyword"
            v-model:application="moduleFilters.application"
            v-model:filter="moduleFilters.filter"
            class="body"
            :draft="draft"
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
            @busy="memberBusy = $event"
            @dirty="memberDirty = $event"
          />
          <div v-else class="form-body body">
            <template v-if="tab === 'group'">
              <h3>{{ t('platform.role.includes', '包含的角色') }}</h3>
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
              :modules="definition.modules"
            />
            <template v-else-if="tab === 'settings'">
              <RoleSettingsFields
                v-model:record="settings"
                :scope="selection?.label"
                :candidates="groupCandidates"
                :disabled="!editable || !may('update')"
              />
              <div v-if="!managed" class="lifecycle">
                <UiButton v-if="isEnabled && may('disable')" :disabled="busy" @click="lifecycle('disable')">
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
          <footer v-else-if="(tab === 'settings' || tab === 'group') && !managed && may('update')">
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
      </article>
      <div v-else class="center">
        <UiEmpty v-if="!loading" :description="t('platform.role.select', '选择或新建一个角色')" />
      </div>
      <div v-if="current && filteredOut" class="center outside-filter">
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
    </div>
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
  </main>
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
  display: grid;
  grid-template-rows: minmax(0, 1fr);
  grid-template-columns: clamp(254px, 23%, 324px) minmax(0, 1fr);
  overflow: hidden;
  border-radius: 10px;
  background: var(--muyun-surface);
  border: 1px solid var(--muyun-border-color);
}
aside,
article {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
aside {
  padding: 16px 14px 0;
  gap: 12px;
  background: var(--muyun-hover-subtle);
  border-inline-end: 1px solid var(--muyun-border-color);
}
header,
.headline,
.scope,
.create,
.list-group,
.role-row,
.meta,
nav,
footer,
.lifecycle {
  display: flex;
  align-items: center;
  gap: 8px;
}
h2,
h3,
p {
  margin: 0;
}
h2 {
  font-weight: 600;
  font-size: 18px;
  overflow-wrap: anywhere;
}
h3 {
  font-size: 16px;
}
header {
  justify-content: space-between;
  padding-inline: 4px;
}
button:not(.ant-btn) {
  font: inherit;
  color: inherit;
  border: 0;
  background: transparent;
  cursor: pointer;
}
button:not(.ant-btn):disabled {
  cursor: default;
}
button.scope {
  padding: 9px 10px;
  border: 1px solid var(--muyun-border-color);
  border-radius: 6px;
  background: var(--muyun-surface);
  font-size: 13px;
  text-align: start;
}
.scope span,
.list-group,
.meta,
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
.create :deep(button) {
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
.role-heading {
  padding: 18px 20px 0;
}
.headline {
  flex-wrap: wrap;
  gap: 12px;
}
.headline h2 {
  font-size: 20px;
}
.copy-role {
  margin-inline-start: auto;
}
.badge {
  font-size: 12px;
  border-radius: 4px;
  padding: 3px 8px;
  background: var(--muyun-surface-muted);
}
.meta {
  flex-wrap: wrap;
  gap: 0;
  font-size: 13px;
  margin-top: 6px;
}
.meta span + span:before {
  content: '·';
  padding: 0 10px;
}
.callout {
  padding: 10px 12px;
  margin-top: 12px;
  background: var(--muyun-surface-muted);
  border-radius: 6px;
  line-height: 1.6;
}
nav {
  padding: 6px 20px 0;
  gap: 24px;
  overflow: auto;
  flex-shrink: 0;
  border-bottom: 1px solid var(--muyun-border-color);
}
nav button:not(.ant-btn) {
  white-space: nowrap;
  padding: 12px 0;
  border-bottom: 2px solid transparent;
}
nav button[aria-current='page'],
nav button:hover:not(.ant-btn) {
  color: var(--muyun-primary);
  border-bottom-color: var(--muyun-primary);
  font-weight: 500;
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
  padding: 18px 20px;
  overflow: auto;
}
.form-body p {
  margin: 10px 0 18px;
  line-height: 1.6;
}
.lifecycle {
  padding-top: 16px;
  border-top: 1px solid var(--muyun-border-color);
  margin-top: 20px;
}
footer {
  padding: 12px 20px;
  border-top: 1px solid var(--muyun-border-color);
  flex-wrap: wrap;
  justify-content: flex-end;
}
footer p {
  flex: 1;
  font-size: 13px;
}
.problem {
  color: var(--muyun-danger-text);
}
.scope-tree {
  height: min(460px, 58vh);
  display: grid;
  grid-template-rows: minmax(0, 1fr);
}
.go-back {
  display: none;
}
@container role-page (max-width:800px) {
  .role-layout {
    grid-template-columns: 1fr;
  }
  .show-list .role-layout > article,
  .show-list .role-layout > .center,
  .role-page:not(.show-list) aside {
    display: none;
  }
  .go-back {
    display: inline-flex;
    margin-bottom: 6px;
    padding-inline: 0;
  }
  .role-heading {
    padding: 8px 12px 0;
  }
  .headline h2 {
    font-size: 18px;
  }
  nav {
    padding: 4px 12px 0;
    gap: 16px;
  }
  footer {
    padding: 10px 12px;
  }
  footer p {
    flex-basis: 100%;
  }
  aside {
    border: none;
  }
  .form-body {
    padding: 12px;
  }
}
</style>
