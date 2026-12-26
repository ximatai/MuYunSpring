<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, ref, shallowRef, useId, watch } from 'vue';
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
  type ListRecordSelection,
} from '@muyun/platform-components';
import {
  parseModuleRecordLink,
  useWorkbenchNavigation,
  pageInstanceKeyOf,
  tabKeyOf,
} from '@muyun/platform-workbench';
import { UiButton, UiEmpty, UiError, UiInput, UiRadioGroup, UiSelect, UiSpin } from '@muyun/vue-ui-antdv';
import { createRoleGrantClient } from './roleGrantClient';
import { membershipLabels } from './roleMembership';
import { permissionModuleLabels, rolePresentation } from './rolePresentation';
import RolePermissionOverviewPanel from './RolePermissionOverviewPanel.vue';
import PermissionRecordPicker from './PermissionRecordPicker.vue';
import PermissionDiagnosis from './PermissionDiagnosis.vue';
import { useAuthenticationScope, useCurrentUserContext } from '../platform-admin-runtime/currentUserContext';
import RoleTenantPicker from './RoleTenantPicker.vue';

import { usePageDescriptor } from '../app/pageRouteContext';
import type { InspectionTarget } from './permissionQueryWorkspaceView';
import RoleSourceLink from './RoleSourceLink.vue';
import RoleGrantValidity from './RoleGrantValidity.vue';
import { watchGrantDeadlines } from './useRoleGrantDraft';
const props = defineProps<Partial<InspectionTarget>>();
const user = useCurrentUserContext();
const authentication = useAuthenticationScope();
const identity = computed(() => JSON.stringify([user?.value?.userId, user?.value?.tenantId]));
const system = computed(() => !!user?.value?.system);
const tenant = ref(props.tenantId);
const canBrowse = computed(() => (!user || !!user.value) && (!system.value || !!tenant.value));
const language = useLanguageContext();
const t = language.t;
const { job, roleNames } = membershipLabels(language);
const navigation = useWorkbenchNavigation();
const page = usePageDescriptor();
// A new workspace navigation carries a fresh target even when its URL is identical.
// Renaming the tab and focusing a cached tab both retain the original target.
const pageTarget = computed(() =>
  page.value?.pageType === 'business-route' ? page.value.target : undefined,
);
const entry = computed(() => ({
  userId: props.userId,
  tenantId: props.tenantId,
  moduleAlias: props.moduleAlias,
  actionCode: props.actionCode,
  target: props.userId ? pageTarget.value : undefined,
}));
let appliedEntry: typeof entry.value | undefined;
const overviewKeyword = ref('');
const visible = ref(true);
const http = withHttpHeaders(useModuleHttpClient(), () => ({
  'X-MuYun-Tenant-Id': system.value ? tenant.value : undefined,
}));
const client = createRoleGrantClient(http);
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
const recordText = ref('');
const selection = shallowRef<ListRecordSelection>();
const confirmedRecord = ref<string>();
// Keep only the intent to repeat a submitted check. The evidence never survives deactivation.
let submitted = false;
const recordMode = ref('link');
const listMenu = computed(() =>
  moduleAlias.value ? navigation?.records?.standardList(moduleAlias.value) : undefined,
);
const recordModes = computed(() => [
  { value: 'link', label: t('platform.role.detail-link', '详情链接') },
  { value: 'id', label: t('platform.role.manual-id', '记录 ID') },
  ...(listMenu.value ? [{ value: 'lookup', label: t('platform.role.find-record', '搜索记录') }] : []),
]);
const recordLink = computed(() =>
  recordMode.value === 'link'
    ? (navigation?.records?.parse ?? parseModuleRecordLink)(recordText.value.trim())
    : undefined,
);
const recordId = computed(() =>
  recordMode.value === 'lookup'
    ? (selection.value?.id ?? '')
    : recordMode.value === 'link'
      ? (recordLink.value?.id ?? '')
      : recordText.value.trim(),
);
const recordErrorId = useId();
const invalidRecordLink = computed(
  () =>
    recordMode.value === 'link' &&
    !!recordText.value.trim() &&
    (!recordLink.value || recordLink.value.moduleAlias !== moduleAlias.value),
);
const recordIncomplete = computed(
  () =>
    invalidRecordLink.value ||
    (recordMode.value === 'lookup' && (!recordId.value || confirmedRecord.value !== recordId.value)),
);
watch(
  listMenu,
  () => {
    if (recordMode.value === 'lookup') changeRecordMode('link');
  },
  { flush: 'sync' },
);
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
  changeRecordMode('link');
}
function changeRecordMode(mode: string) {
  recordMode.value = mode;
  selection.value = undefined;
  recordText.value = '';
}
function changeRecord(value: string) {
  if (recordMode.value === 'id' && /^(?:[a-z][a-z\d+.-]*:\/\/|https?:|\/)/i.test(value.trim()))
    recordMode.value = 'link';
  recordText.value = value;
  const link = recordLink.value;
  if (
    link &&
    link.moduleAlias !== moduleAlias.value &&
    moduleOptions.value.some((m) => m.value === link.moduleAlias)
  ) {
    moduleAlias.value = link.moduleAlias;
    actionCode.value = '';
  }
}
function recordKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.isComposing) void inspect();
}
watch(
  [moduleAlias, actionCode, recordId, recordMode, invalidRecordLink],
  () => {
    submitted = false;
    clearResult();
  },
  { flush: 'sync' },
);
watch(
  [recordId, recordMode, mode, visible, loading],
  () => {
    confirmedRecord.value = undefined;
  },
  { flush: 'sync' },
);
function confirmRecord(value?: ListRecordSelection) {
  if (!visible.value || loading.value || mode.value !== 'diagnose' || recordMode.value !== 'lookup') return;
  selection.value = value;
  confirmedRecord.value = value?.id;
  if (recordIncomplete.value) clearResult();
  else if (submitted && !result.value) void inspect();
}
async function chooseAccount(value: unknown, intent: 'select' | 'verify' | 'refresh' = 'select') {
  const refresh = intent === 'refresh';
  const requestedEntry = entry.value;
  const replay = refresh && mode.value === 'diagnose' && submitted;
  const userId = String(value ?? '');
  const request = ++accountRevision;
  selected.value = userId;
  if (!refresh) snapshot.value = undefined;
  overviewError.value = false;
  clearResult();
  const inspection = inspectionRevision;
  if (!refresh) {
    overviewKeyword.value = '';
    appliedEntry = undefined;
    submitted = false;
    chooseModule('');
    mode.value = 'overview';
  }
  loading.value = !!userId;
  if (!userId) return;
  try {
    const account = await client.overview(userId);
    if (accountRevision !== request) return;
    if (userId !== account.userId) {
      snapshot.value = undefined;
      return;
    }
    snapshot.value = account;
    loading.value = false;
    const verify = intent === 'verify' || (refresh && !appliedEntry && userId === requestedEntry.userId);
    appliedEntry = requestedEntry;
    if (refresh && moduleAlias.value) {
      if (!account.modules.some((m) => m.moduleAlias === moduleAlias.value)) chooseModule('');
      else if (!actions.value.some((a) => a.value === actionCode.value)) actionCode.value = '';
      else if (replay && inspection === inspectionRevision) void inspect();
    } else if (verify && props.moduleAlias && props.actionCode) {
      // URL state may only select an action in this account's authorized catalogue.
      const action = account.actions.find(
        (item) => item.moduleAlias === props.moduleAlias && item.actionCode === props.actionCode,
      );
      if (action && account.modules.some((m) => m.moduleAlias === action.moduleAlias)) diagnose(action);
    }
  } catch (cause) {
    if (accountRevision !== request) return;
    snapshot.value = undefined;
    overviewError.value = true;
    report(cause);
  } finally {
    if (accountRevision === request) loading.value = false;
  }
}
function changeMode(next: string) {
  if (next !== 'overview' && next !== 'diagnose') return;
  if (next === mode.value) return;
  mode.value = next;
  if (next === 'overview') clearResult();
  else if (submitted) void inspect();
  if (scroll.value) scroll.value.scrollTop = 0;
}
function diagnose(action?: RolePermissionAction) {
  submitted = false;
  changeMode('diagnose');
  chooseModule(action?.moduleAlias);
  if (!action) return;
  actionCode.value = action.actionCode;
  void inspect();
}
async function inspect() {
  if (
    !visible.value ||
    loading.value ||
    mode.value !== 'diagnose' ||
    !overview.value ||
    !actionCode.value ||
    !moduleAlias.value ||
    inspecting.value ||
    recordIncomplete.value
  )
    return;
  submitted = true;
  const request = ++inspectionRevision;
  inspecting.value = true;
  result.value = undefined;
  try {
    const evidence = await client.explain({
      userId: selected.value,
      moduleAlias: moduleAlias.value,
      actionCode: actionCode.value,
      recordId: recordId.value || undefined,
    });
    if (request === inspectionRevision) result.value = evidence;
  } catch (cause) {
    if (request === inspectionRevision) report(cause);
  } finally {
    if (request === inspectionRevision) inspecting.value = false;
  }
}
// Labels may be derived only from the current authorized account, never a name passed in a URL.
const tabTitle = computed(() => {
  const account = snapshot.value;
  const title = t('platform.role.inspection', '权限查询');
  if (!account || account.userId !== props.userId) return title;
  const action = mode.value === 'diagnose' && actions.value.find((item) => item.value === actionCode.value);
  return [account.username || account.userId, action ? action.label : title].join(' · ');
});
watch(
  [visible, loading, tabTitle],
  ([shown, pending, title]) => {
    if (shown && !pending) titleForAccount(title);
  },
  { flush: 'post' },
);
// A cached person tab belongs to its original account. A menu lookup belongs to the user's selection.
function titleForAccount(title: string) {
  const key = page.value && (pageInstanceKeyOf(page.value) ?? tabKeyOf(page.value));
  if (props.userId && key) navigation?.setTabName(key, title);
}
watchGrantDeadlines(
  () => [...(snapshot.value?.sources ?? []), ...(result.value?.roles ?? [])],
  () => {
    if (visible.value && selected.value && canBrowse.value && !loading.value)
      void chooseAccount(selected.value, 'refresh');
  },
);
onDeactivated(() => {
  visible.value = false;
});
onActivated(() => {
  if (props.userId && props.tenantId) tenant.value = props.tenantId;
  visible.value = true;
});
watch(
  [entry, tenant, system, visible, identity, () => authentication?.value, canBrowse],
  ([requested, value, isSystem, shown, principal, session, allowed], previous) => {
    const { userId } = requested;
    const scopeChanged =
      previous[1] !== value ||
      previous[2] !== isSystem ||
      previous[4] !== principal ||
      previous[5] !== session;
    if (scopeChanged || !allowed) {
      accountReload.value++;
      appliedEntry = undefined;
      overviewKeyword.value = '';
      if (previous.length) titleForAccount(t('platform.role.inspection', '权限查询'));
      selected.value = '';
      submitted = false;
      chooseModule('');
      mode.value = 'overview';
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
      userId && matchesTenant
        ? userId
        : returning && !userId && !previous[0]?.userId
          ? selected.value
          : undefined;
    const resume = returning && !!target && target === selected.value && appliedEntry === requested;
    void chooseAccount(target, resume ? 'refresh' : target && target === userId ? 'verify' : 'select');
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
        @update:value="chooseAccount($event)"
      />
      <UiButton
        :disabled="loading || inspecting || !canBrowse"
        icon-name="reload"
        @click="selected ? chooseAccount(selected, 'refresh') : accountReload++"
      >
        {{ t('platform.role.refresh', '刷新') }}
      </UiButton>
    </header>
    <div v-if="loading" class="center">
      <UiSpin :tip="t('platform.role.checking', '正在查询权限')" />
    </div>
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
              <RoleSourceLink
                :tenant-id="system ? tenant : user?.tenantId"
                :role-id="source.roleId"
                :origin="overview.roleOrigins?.[source.roleId]"
                :title="titles.get(source.roleId)"
              />
              <small v-if="source.groupRoleId"
                ><RoleSourceLink
                  :tenant-id="system ? tenant : user?.tenantId"
                  :role-id="source.groupRoleId"
                  :origin="overview.roleOrigins?.[source.groupRoleId]"
                  :title="
                    t('platform.role.via-group', '来自角色组「{name}」', {
                      name: titles.get(source.groupRoleId),
                    })
                  "
              /></small>
              <small v-else>{{
                source.sourceType === 'employment'
                  ? t('platform.role.by-job', '按任职分配')
                  : t('platform.role.by-account', '按账号分配')
              }}</small>
              <RoleGrantValidity v-if="source.expiresAt" :terms="source" />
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
              v-model:keyword="overviewKeyword"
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
            <div class="record-field">
              <div class="record-method">
                <span>{{ t('platform.role.record-id', '记录（可选）') }}</span>
                <UiRadioGroup
                  :aria-label="t('platform.role.record-method', '记录定位方式')"
                  :value="recordMode"
                  :options="recordModes"
                  size="small"
                  @update:value="changeRecordMode"
                />
              </div>
              <PermissionRecordPicker
                v-if="recordMode === 'lookup' && listMenu"
                :key="listMenu.id"
                :menu="listMenu"
                :http="http"
                :selection="selection"
                @select="confirmRecord"
              />
              <UiInput
                v-else
                :aria-label="
                  recordMode === 'id'
                    ? t('platform.role.manual-id', '记录 ID')
                    : t('platform.role.detail-link', '详情链接')
                "
                :value="recordText"
                allow-clear
                :invalid="invalidRecordLink"
                :aria-describedby="invalidRecordLink ? recordErrorId : undefined"
                :placeholder="
                  recordMode === 'id'
                    ? t('platform.role.manual-id-hint', '输入记录 ID，不能使用名称')
                    : t('platform.role.record-hint', '粘贴记录详情链接')
                "
                @update:value="changeRecord"
                @keydown="recordKeydown"
              />
            </div>
            <UiError
              v-if="invalidRecordLink"
              :id="recordErrorId"
              inline
              class="record-error"
              :message="
                t('platform.role.invalid-record-link', '请粘贴本站的标准记录详情链接，或选择「{method}」。', {
                  method: listMenu
                    ? t('platform.role.find-record', '搜索记录')
                    : t('platform.role.manual-id', '记录 ID'),
                })
              "
            />
            <UiButton
              type="primary"
              icon-name="search"
              :disabled="!moduleAlias || !actionCode || recordIncomplete"
              :loading="inspecting"
              @click="inspect"
            >
              {{ t('platform.role.diagnose', '诊断') }}
            </UiButton>
          </div>
          <PermissionDiagnosis
            v-if="!invalidRecordLink && result"
            :has-record="!!recordId.trim()"
            :tenant-id="system ? tenant : user?.tenantId"
            :result="result"
            :overview="overview"
          />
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
header {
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
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr)) minmax(300px, 1.5fr) auto;
  align-items: end;
  gap: 6px 12px;
  margin-bottom: 22px;
}
.record-error {
  grid-area: 2 / 3 / auto / -1;
}
.record-field,
.fields label {
  display: grid;
  gap: 6px;
  min-width: 0;
}
.record-method {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px;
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
    grid-template-columns: minmax(0, 1fr);
    row-gap: 12px;
  }
  .record-error {
    grid-area: auto;
  }
}
</style>
