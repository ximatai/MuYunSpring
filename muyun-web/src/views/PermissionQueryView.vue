<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, ref, shallowRef, watch } from 'vue';
import { useLanguageContext, useModuleHttpClient, withHttpHeaders } from '@muyun/web-core';
import type {
  RolePermissionAction,
  RolePermissionExplanation,
  RolePermissionOverview,
} from '@muyun/web-contracts';
import {
  ManagementTabs,
  ReferencePicker,
  createUserReferencePickerProvider,
  userReferencePickerColumns,
  presentPlatformError,
} from '@muyun/platform-components';
import { moduleDetailRecordId, tryPageDescriptorFromUrl } from '@muyun/platform-workbench';
import { UiButton, UiEmpty, UiInput, UiSelect, UiSpin } from '@muyun/vue-ui-antdv';
import { createRoleGrantClient } from './roleGrantClient';
import { membershipLabels } from './roleMembership';
import { permissionModuleLabels, rolePresentation } from './rolePresentation';
import RolePermissionOverviewPanel from './RolePermissionOverviewPanel.vue';
import PermissionDiagnosis from './PermissionDiagnosis.vue';
import { useAuthenticationScope, useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';
import RoleTenantPicker from './RoleTenantPicker.vue';

const props = defineProps<{ userId?: string; tenantId?: string }>();
const user = useCurrentUserContext();
const authentication = useAuthenticationScope();
const identity = computed(() => JSON.stringify([user?.value?.userId, user?.value?.tenantId]));
const system = computed(() => !!user?.value?.system);
const tenant = ref(props.tenantId);
const canBrowse = computed(() => (!user || !!user.value) && (!system.value || !!tenant.value));
const language = useLanguageContext();
const t = language.t;
const { job, roleNames } = membershipLabels(language);
const client = createRoleGrantClient(
  withHttpHeaders(useModuleHttpClient(), () => ({
    'X-MuYun-Tenant-Id': system.value ? tenant.value : undefined,
  })),
);
const { actionTitle } = rolePresentation(language);
const selected = ref('');
const accountReload = ref(0);
const accountColumns = userReferencePickerColumns.filter((column) => column.key === 'account');
function candidate(id: string, username?: string) {
  return { id, title: username || id, account: username || id };
}
const overviewError = ref(false);
const snapshot = shallowRef<RolePermissionOverview>();
const overview = computed(() => {
  const data = snapshot.value;
  if (!data) return;
  const names = roleNames(data.roles, data.roleOrigins);
  return { ...data, roles: data.roles.map((role) => ({ ...role, title: names.get(role.id)! })) };
});
const loading = ref(false);
const mode = ref<'overview' | 'diagnose'>('overview');
const tabs = computed(() => [
  { key: 'overview', title: t('platform.role.overview', '权限概览') },
  { key: 'diagnose', title: t('platform.role.diagnosis', '权限诊断') },
]);
const moduleAlias = ref('');
const actionCode = ref('');
const recordId = ref('');
const invalidRecordLink = ref(false);
const inspecting = ref(false);
const result = shallowRef<RolePermissionExplanation>();
const scroll = ref<HTMLElement>();
let accountRevision = 0;
let inspectionRevision = 0;
// The inspection endpoint projects account names only. Never fall back to the general IAM directory.
const accounts = computed(() =>
  createUserReferencePickerProvider({
    sourceIdentity: {
      targetModuleAlias: 'iam.user',
      source: { kind: 'businessPurpose', id: 'iam.permission_query.accounts' },
      authorizationScope: system.value ? tenant.value : user?.value?.tenantId,
    },
    async searchPage({ keyword, pageNum, pageSize }) {
      const result = await client.inspectionAccounts({
        keyword: keyword || undefined,
        page: { pageNum, pageSize },
      });
      return {
        records: result.records.map(({ id, username }) => candidate(id, username)),
        total: result.total,
      };
    },
    async resolveUsers(ids) {
      // The only persisted selection is the subject of this authorized overview.
      const subject = snapshot.value;
      return subject && ids.includes(subject.userId) ? [candidate(subject.userId, subject.username)] : [];
    },
  }),
);
const moduleName = computed(() => permissionModuleLabels(overview.value?.modules ?? []));
const moduleOptions = computed(() =>
  (overview.value?.modules ?? []).map((m) => ({
    label: moduleName.value(m.moduleAlias, true),
    value: m.moduleAlias,
  })),
);
const actions = computed(() =>
  (overview.value?.actions ?? [])
    .filter((a) => a.moduleAlias === moduleAlias.value)
    .map((a) => ({ label: actionTitle(a), value: a.actionCode })),
);
const titles = computed(() => new Map(overview.value?.roles.map((r) => [r.id, r.title])));
watch(
  () => props.tenantId,
  (value) => {
    tenant.value = value;
  },
  { flush: 'sync' },
);
function report(cause: unknown) {
  presentPlatformError(cause, { language, source: 'permission-query', phase: 'load' });
}
function clearResult() {
  inspectionRevision++;
  inspecting.value = false;
  result.value = undefined;
}
function chooseModule(value: unknown) {
  moduleAlias.value = String(value ?? '');
  actionCode.value = '';
  recordId.value = '';
  invalidRecordLink.value = false;
}
function recordFromLink(text: string) {
  let url: URL;
  try {
    url = new URL(text, window.location.origin);
  } catch {
    return;
  }
  // Only read standard, unscoped record links. Never follow a URL or adopt its query as request options.
  if (
    url.origin !== window.location.origin ||
    url.username ||
    url.password ||
    url.hash ||
    url.searchParams.size !== 2 ||
    !url.searchParams.has('mode') ||
    !url.searchParams.has('recordId')
  )
    return;
  const page = tryPageDescriptorFromUrl(url.pathname + url.search);
  if (page?.pageType !== 'dynamic-module') return;
  const id = moduleDetailRecordId(page);
  if (!id || !moduleOptions.value.some((m) => m.value === page.target.moduleAlias)) return;
  return { id, module: page.target.moduleAlias };
}
function changeRecord(value: string) {
  const text = value.trim();
  invalidRecordLink.value = false;
  if (!/^(?:[a-z][a-z\d+.-]*:\/\/|https?:|\/)/i.test(text)) {
    recordId.value = value;
    return;
  }
  const record = recordFromLink(text);
  if (!record) {
    invalidRecordLink.value = true;
    recordId.value = value;
    return;
  }
  if (moduleAlias.value !== record.module) chooseModule(record.module);
  recordId.value = record.id;
}
function recordKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.isComposing) void inspect();
}
watch([moduleAlias, actionCode, recordId], clearResult, { flush: 'sync' });
async function chooseAccount(value: unknown) {
  const userId = String(value ?? '');
  const request = ++accountRevision;
  selected.value = userId;
  snapshot.value = undefined;
  overviewError.value = false;
  clearResult();
  chooseModule('');
  mode.value = 'overview';
  loading.value = !!userId;
  if (!userId) return;
  try {
    const account = await client.overview(userId);
    if (accountRevision === request && userId === account.userId) snapshot.value = account;
  } catch (cause) {
    if (accountRevision !== request) return;
    overviewError.value = true;
    report(cause);
  } finally {
    if (accountRevision === request) loading.value = false;
  }
}
function changeMode(next: string) {
  if (next !== 'overview' && next !== 'diagnose') return;
  mode.value = next;
  if (scroll.value) scroll.value.scrollTop = 0;
}
function diagnose(action?: RolePermissionAction) {
  changeMode('diagnose');
  chooseModule(action?.moduleAlias);
  if (!action) return;
  actionCode.value = action.actionCode;
  void inspect();
}
async function inspect() {
  if (
    !overview.value ||
    !actionCode.value ||
    !moduleAlias.value ||
    inspecting.value ||
    invalidRecordLink.value
  )
    return;
  const request = ++inspectionRevision;
  inspecting.value = true;
  result.value = undefined;
  try {
    const evidence = await client.explain({
      userId: selected.value,
      moduleAlias: moduleAlias.value,
      actionCode: actionCode.value,
      recordId: recordId.value.trim() || undefined,
    });
    if (request === inspectionRevision) result.value = evidence;
  } catch (cause) {
    if (request === inspectionRevision) report(cause);
  } finally {
    if (request === inspectionRevision) inspecting.value = false;
  }
}
// A cached person tab belongs to its original account. A menu lookup belongs to the user's selection.
const visible = ref(true);
onDeactivated(() => {
  visible.value = false;
});
onActivated(() => {
  if (props.userId && props.tenantId) tenant.value = props.tenantId;
  visible.value = true;
});
watch(
  [() => props.userId, tenant, system, visible, identity, () => authentication?.value, canBrowse],
  ([userId, value, isSystem, shown, principal, session, allowed], previous) => {
    const scopeChanged =
      previous[1] !== value ||
      previous[2] !== isSystem ||
      previous[4] !== principal ||
      previous[5] !== session;
    if (scopeChanged || !allowed) {
      accountReload.value++;
      selected.value = '';
    }
    if (!shown || !allowed) {
      accountRevision++;
      loading.value = false;
      overviewError.value = false;
      snapshot.value = undefined;
      clearResult();
      return;
    }
    const returning = previous[3] === false && !scopeChanged;
    const matchesTenant = isSystem
      ? value === props.tenantId
      : !props.tenantId || !user?.value?.tenantId || user.value.tenantId === props.tenantId;
    const target =
      userId && matchesTenant ? userId : returning && !userId && !previous[0] ? selected.value : undefined;
    void chooseAccount(target);
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  accountRevision++;
  inspectionRevision++;
});
</script>
<template>
  <main class="permission-query">
    <header>
      <h2>{{ t('platform.role.inspection', '权限查询') }}</h2>
      <RoleTenantPicker v-if="system" v-model:value="tenant" />
      <ReferencePicker
        v-if="visible && canBrowse"
        :key="accountReload"
        class="account-select"
        mode="dropdown"
        :value="snapshot?.userId"
        :provider="accounts"
        :columns="accountColumns"
        :page-size="40"
        :dropdown-search-delay="230"
        :title="t('platform.role.account', '账号')"
        :placeholder="t('platform.role.search-user', '输入账号名搜索')"
        :search-placeholder="t('platform.role.search-user', '输入账号名搜索')"
        @update:value="chooseAccount"
      />
      <UiButton
        :disabled="loading || inspecting || !canBrowse"
        icon-name="reload"
        @click="selected ? chooseAccount(selected) : accountReload++"
      >
        {{ t('platform.role.refresh', '刷新') }}
      </UiButton>
    </header>
    <div v-if="loading" class="center"><UiSpin :tip="t('platform.role.checking', '正在查询权限')" /></div>
    <div v-else-if="!overview" class="center">
      <UiEmpty
        :description="
          system && !tenant
            ? t('platform.role.select-tenant', '选择目标租户')
            : overviewError
              ? t(
                  'platform.role.admin-only',
                  '查询不可用。请确认已进入有效租户，具有管理员权限，且目标账号已启用。',
                )
              : t('platform.role.select-account', '请选择当前租户的账号，查看权限来源或诊断具体操作。')
        "
      />
    </div>
    <template v-else>
      <ManagementTabs
        class="query-tabs"
        :tabs="tabs"
        :label="t('platform.role.inspection', '权限查询')"
        :active-key="mode"
        @update:active-key="changeMode"
      />
      <div ref="scroll" class="scroll">
        <div v-if="mode === 'overview'" class="overview">
          <section>
            <h3>{{ t('platform.role.identity', '角色与身份') }}</h3>
            <p v-if="overview.tenantAdministrator" class="admin">
              {{ t('platform.role.admin-help', '此账号是租户管理员，部分操作由管理员身份直接允许。') }}
            </p>
            <div v-for="(source, i) in overview.sources" :key="i" class="source">
              <strong>{{ titles.get(source.roleId) }}</strong>
              <small v-if="source.groupRoleId">{{
                t('platform.role.via-group', '来自角色组「{name}」', { name: titles.get(source.groupRoleId) })
              }}</small>
              <small v-else>{{
                source.sourceType === 'employment'
                  ? t('platform.role.by-job', '按任职分配')
                  : t('platform.role.by-account', '按账号分配')
              }}</small>
              <small v-if="source.sourceType === 'employment' && overview.positions[source.sourceId]">
                {{ job(overview.positions[source.sourceId]!) }}
              </small>
            </div>
            <p v-if="!overview.sources.length">
              {{
                t('platform.role.no-roles-for-user', '此账号没有生效的角色分配。默认规则仍可能允许部分操作。')
              }}
            </p>
          </section>
          <section>
            <h3>{{ t('platform.role.configuration', '角色授予的功能与范围') }}</h3>
            <RolePermissionOverviewPanel
              :actions="overview.actions"
              :roles="overview.roles"
              :modules="overview.modules"
              @diagnose="diagnose"
            />
          </section>
        </div>
        <div v-else class="diagnosis">
          <div class="fields">
            <label
              >{{ t('platform.role.module', '模块')
              }}<UiSelect
                :options="moduleOptions"
                :value="moduleAlias || undefined"
                show-search
                :placeholder="t('platform.role.select-module-hint', '选择模块')"
                @update:value="chooseModule"
            /></label>
            <label
              >{{ t('platform.role.action', '动作')
              }}<UiSelect
                :options="actions"
                :value="actionCode || undefined"
                :disabled="!moduleAlias"
                show-search
                :placeholder="t('platform.role.select-action', '选择动作')"
                @update:value="actionCode = String($event ?? '')"
            /></label>
            <label
              >{{ t('platform.role.record-id', '记录（可选）')
              }}<UiInput
                :value="recordId"
                allow-clear
                :invalid="invalidRecordLink"
                :placeholder="t('platform.role.record-hint', '输入记录 ID 或粘贴详情链接')"
                @update:value="changeRecord"
                @keydown="recordKeydown"
            /></label>
            <UiButton
              type="primary"
              icon-name="search"
              :disabled="!moduleAlias || !actionCode || invalidRecordLink"
              :loading="inspecting"
              @click="inspect"
            >
              {{ t('platform.role.diagnose', '诊断') }}
            </UiButton>
          </div>
          <p v-if="invalidRecordLink" role="alert">
            {{ t('platform.role.invalid-record-link', '请粘贴本站的标准记录详情链接，或直接输入记录 ID。') }}
          </p>
          <PermissionDiagnosis v-else-if="result" :result="result" :overview="overview" />
        </div>
      </div>
    </template>
  </main>
</template>
<style scoped>
.permission-query {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--muyun-surface);
  border: 1px solid var(--muyun-border);
  border-radius: 10px;
  container: permission-query / inline-size;
  overflow: hidden;
  font-size: 14px;
}
header,
.fields {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  padding: 16px 16px 8px;
  gap: 12px;
}
header .account-select {
  flex: 1 1 200px;
  max-width: 430px;
  min-width: 0;
}
.query-tabs {
  flex-shrink: 0;
  margin-inline: 16px;
}
h2,
h3 {
  font-size: 18px;
  font-weight: 600;
  margin: 0 16px 0 0;
}
h3 {
  font-size: 16px;
  margin-bottom: 12px;
}
p,
small {
  color: var(--muyun-text-muted);
  line-height: 1.6;
}
.center {
  display: grid;
  place-items: center;
  flex: 1;
}
.scroll {
  min-height: 0;
  overflow: auto;
  padding: 16px;
}
.overview {
  display: grid;
  grid-template-columns: minmax(215px, 26%) minmax(0, 1fr);
  gap: 28px;
}
.source {
  display: grid;
  gap: 4px;
  padding: 12px 0;
  border-bottom: 1px solid var(--muyun-border);
}
.admin {
  background: var(--muyun-selected);
  padding: 12px;
  border-radius: 8px;
  color: var(--muyun-primary);
}
.fields {
  align-items: end;
  padding: 0;
  margin-bottom: 22px;
}
[role='alert'] {
  color: var(--muyun-danger-soft-text, var(--muyun-danger-text));
}
.fields label {
  display: grid;
  gap: 6px;
  flex: 1 1 170px;
  min-width: 0;
}
@container permission-query (max-width:740px) {
  .overview {
    grid-template-columns: minmax(0, 1fr);
  }
  .query-tabs {
    margin-inline: 12px;
  }
  header,
  .scroll {
    padding: 12px;
  }
  h2 {
    width: 100%;
  }
  .fields {
    display: grid;
    grid-template-columns: 1fr;
  }
}
</style>
