import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef } from 'vue';
import type { Role, RoleKind, RolePermissionWorkspace } from '@muyun/web-contracts';
import {
  createModuleCrudClient,
  presentationLabel,
  useLanguageContext,
  useModuleContext,
  withHttpHeaders,
} from '@muyun/web-core';
import { useWorkspaceViewUnsavedState } from '@muyun/platform-workbench';
import { confirmAction } from '@muyun/vue-ui-antdv';
import { handlePlatformActionSuccess, presentPlatformError } from '@muyun/platform-components';
import type { ModulePageNavigatorExtensionContext } from '@muyun/dynamic-page-runtime';
import { createRoleScopeSelectionClient } from '../platform-admin-runtime/role/roleScopeSelectionClient';
import { createRoleGrantClient } from './roleGrantClient';
import { createPermissionDraft, summarizePermissions, type PermissionDraft } from './rolePermissionDraft';
import type { RoleMembersTarget } from './roleMembersWorkspaceView';
import { rolePresentation } from './rolePresentation';

export type RoleTab = 'permissions' | 'scopes' | 'group' | 'members' | 'overview' | 'settings';
type IdentifiedRole = Role & { id: string; targetOrganizationId?: string; ownerTitle?: string };
interface ScopeSelection {
  key: string;
  label: string;
}
export type RoleFormMode = 'standard' | 'group' | 'copy';

export function useRoleManagement(target?: RoleMembersTarget) {
  const language = useLanguageContext();
  const t = language.t;
  const { assignment, changesLabel } = rolePresentation(language);
  const moduleAlias = 'iam.role';
  const context = useModuleContext<Role>({ moduleAlias });
  const client = createRoleGrantClient(context.http);
  const scopes = createRoleScopeSelectionClient(context.http);
  const selection = shallowRef<ScopeSelection>();
  const pendingScope = shallowRef<ScopeSelection>();
  const canSwitchScope = ref(false);
  const roles = ref<IdentifiedRole[]>([]);
  const current = ref<IdentifiedRole>();
  const tab = ref<RoleTab>('permissions');
  const filter = ref('');
  const moduleFilters = reactive({ roleId: '', keyword: '', application: '', filter: 'all' });
  const loading = ref(false);
  const loadingRole = ref(false);
  const error = ref(false);
  const roleError = ref(false);
  const saving = ref(false);
  const busy = computed(() => saving.value || loading.value || loadingRole.value || memberBusy.value);
  const definition = shallowRef<RolePermissionWorkspace>();
  const draft = ref<PermissionDraft>();
  const summary = computed(() => draft.value && summarizePermissions(draft.value));
  const settings = ref<Role>({});
  const creating = ref<{ mode: RoleFormMode; record: Role }>();
  const reviewing = ref(false);
  const memberCount = ref<number>();
  async function review() {
    const role = current.value;
    const request = revision;
    memberCount.value = undefined;
    reviewing.value = true;
    if (!role || !canMembers.value || role.ownerScopeType === 'platform' || !role.assignmentType) return;
    try {
      const count = await client.memberCount(role.id, role.assignmentType);
      if (request === revision && Number.isSafeInteger(count) && count >= 0) memberCount.value = count;
    } catch {
      // The count is informational. Never prevent review when this separate permission is unavailable.
    }
  }
  const memberDirty = ref(false);
  const memberBusy = ref(false);
  const membersRevision = ref(0);
  const pendingTarget = shallowRef<{ id: string; tab?: RoleTab }>();
  const missingRole = computed(() => (!loading.value && !error.value ? pendingTarget.value?.id : undefined));
  const compactList = ref(!target);
  let revision = 0;
  const permissionsTab = computed(() => tab.value === 'permissions' || tab.value === 'scopes');
  const settingsDirty = computed(
    () =>
      !!current.value &&
      (['title', 'description', 'sharePolicy', 'memberRoleIds'] as const).some(
        (key) => (settings.value[key] ?? '') !== (current.value?.[key] ?? ''),
      ),
  );
  const dirty = computed(() => !!summary.value?.dirty || settingsDirty.value || memberDirty.value);
  useWorkspaceViewUnsavedState(
    () => current.value?.title || t('platform.role.management', '角色管理'),
    () => dirty.value || !!creating.value,
    () => busy.value,
  );
  const managed = computed(() => current.value?.systemManaged === true);
  const group = computed(() => current.value?.roleKind === 'group');
  const isEnabled = computed(() => current.value?.enabled !== false);
  const canInspect = computed(() => context.can('explainPermissions') === true);
  const canCreate = computed(() => context.can('create') === true && !!selection.value);
  const may = (code: string) => !!current.value && context.can(code, current.value.id) === true;
  const shared = computed(() => !!current.value?.targetOrganizationId);
  const editable = computed(() => !shared.value && !managed.value && !busy.value);
  const canPermissions = computed(() => !shared.value && isEnabled.value && may('rolePermissions'));
  const canMembers = computed(
    () =>
      isEnabled.value &&
      may(current.value?.assignmentType === 'account' ? 'accountRoleGrants' : 'employmentRoleGrants'),
  );
  const canCopy = computed(
    () =>
      canCreate.value &&
      (shared.value ? context.can('rolePermissions') === true : canPermissions.value) &&
      !group.value &&
      !managed.value,
  );
  const groupCandidates = computed(() =>
    roles.value.filter(
      (r) =>
        r.enabled !== false &&
        !r.systemManaged &&
        r.roleKind === 'standard' &&
        r.assignmentType === 'employment',
    ),
  );
  const sections = computed(() => {
    const q = filter.value.trim().toLocaleLowerCase();
    const visible = roles.value.filter(
      (r) => !q || [r.title, r.description, assignment(r)].join(' ').toLocaleLowerCase().includes(q),
    );
    return [
      {
        key: 'standard',
        label: t('platform.role.roles', '普通角色'),
        items: visible.filter((r) => !r.targetOrganizationId && !r.systemManaged && r.roleKind !== 'group'),
      },
      {
        key: 'group',
        label: t('platform.role.groups', '角色组'),
        items: visible.filter((r) => !r.systemManaged && r.roleKind === 'group'),
      },
      {
        key: 'shared',
        label: t('platform.role.shared-roles', '公共角色'),
        items: visible.filter((r) => r.targetOrganizationId),
      },
      {
        key: 'managed',
        label: t('platform.role.managed', '系统维护'),
        items: visible.filter((r) => r.systemManaged),
      },
    ].filter((s) => s.items.length);
  });
  const tabs = computed<{ key: RoleTab; title: string }[]>(() => {
    const items: { key: RoleTab; title: string }[] = [];
    if (group.value) items.push({ key: 'group', title: t('platform.role.includes', '包含的角色') });
    else if (canPermissions.value && (!managed.value || summary.value?.granted))
      items.push(
        { key: 'permissions', title: t('platform.role.permissions', '功能权限') },
        { key: 'scopes', title: t('platform.role.range', '数据范围') },
      );
    if (canMembers.value) items.push({ key: 'members', title: t('platform.role.members', '角色成员') });
    if ((group.value && canPermissions.value) || shared.value)
      items.push({ key: 'overview', title: t('platform.role.overview', '权限概览') });
    items.push({ key: 'settings', title: t('platform.role.settings', '基本设置') });
    return items;
  });
  const scopeContext = computed<ModulePageNavigatorExtensionContext>(() => ({
    moduleAlias,
    selectionKey: pendingScope.value?.key,
    selectSelectionKey(key, info) {
      if (info) pendingScope.value = { key, label: presentationLabel(info.label, info.labelText, language) };
    },
    refreshList() {},
    reload() {},
  }));
  function scopedHttp() {
    return withHttpHeaders(context.http, {
      'X-MuYun-Page-Selection': JSON.stringify({ kind: 'roleScope', key: selection.value!.key }),
    });
  }
  function crud() {
    return createModuleCrudClient<Role>(scopedHttp(), { moduleAlias });
  }
  async function discard() {
    if (busy.value) return false;
    return (
      !dirty.value ||
      (await confirmAction(
        {
          title: t('platform.role.discard-title', '放弃未保存的修改？'),
          content: t('platform.role.discard-help', '继续后，当前草稿中的修改将丢失。'),
          okText: t('platform.role.discard', '放弃修改'),
          danger: true,
        },
        language,
      ))
    );
  }
  function reset() {
    if (moduleFilters.filter === 'modified') moduleFilters.filter = 'all';
    draft.value = definition.value && createPermissionDraft(definition.value);
    settings.value = { ...current.value };
    reviewing.value = false;
    memberDirty.value = false;
    membersRevision.value++;
  }
  function clearRole() {
    current.value = undefined;
    definition.value = undefined;
    roleError.value = false;
    reset();
  }
  async function select(role: IdentifiedRole, wanted?: RoleTab) {
    const request = ++revision;
    clearRole();
    pendingTarget.value = undefined;
    current.value = role;
    settings.value = { ...role };
    if (moduleFilters.roleId !== role.id) {
      Object.assign(moduleFilters, { roleId: role.id, keyword: '', application: '', filter: 'all' });
    }
    loadingRole.value = true;
    try {
      context.invalidateRecordActions?.([role.id]);
      await context.recordActions(role.id);
      if (request !== revision) return;
      if (target) tab.value = 'members';
      if (shared.value || (canPermissions.value && (!target || canMembers.value))) {
        const result = await client.workspace(role.id, role.targetOrganizationId);
        if (request !== revision) return;
        if (result.roleId !== role.id || result.version !== role.version) {
          throw new Error(t('platform.role.stale', '角色已变更，请刷新列表后重试。'));
        }
        if (!result.modules.some((m) => m.applicationAlias === moduleFilters.application)) {
          moduleFilters.application = '';
        }
        definition.value = result;
        if (!target) reset();
      }
      if (!target)
        tab.value = wanted && tabs.value.some((i) => i.key === wanted) ? wanted : tabs.value[0]!.key;
    } catch (cause) {
      if (request !== revision) return;
      roleError.value = true;
      presentPlatformError(cause, { language, source: 'role-management', phase: 'load' });
    } finally {
      if (request === revision) loadingRole.value = false;
    }
  }
  async function load(id?: string, wanted?: RoleTab) {
    const request = ++revision;
    loading.value = true;
    error.value = false;
    pendingTarget.value = id === undefined ? undefined : { id, tab: wanted };
    clearRole();
    roles.value = [];
    try {
      await context.runtime.ready;
      if (!selection.value) {
        const descriptor = await scopes.descriptor(target?.selectionKey);
        if (request !== revision) return;
        const first = target
          ? descriptor.directSelections.find((item) => item.selectionKey === target.selectionKey)
          : descriptor.directSelections[0];
        if (!first) throw new Error(t('platform.role.no-scope', '当前没有可管理的范围。'));
        selection.value = {
          key: first.selectionKey,
          label: presentationLabel(first.label, first.labelText, language),
        };
        canSwitchScope.value = descriptor.directSelections.length > 1 || descriptor.navigations.length > 0;
      }
      const result = new Map<string, IdentifiedRole>();
      const api = crud();
      for (let pageNum = 1; ; pageNum++) {
        const page = await api.query({
          ...(target ? { conditions: [{ fieldName: 'id', operator: 'EQ', values: [target.roleId] }] } : {}),
          page: { pageNum, pageSize: target ? 1 : 100 },
        });
        if (request !== revision) return;
        const count = result.size;
        for (const record of page.records) if (record.id) result.set(record.id, { ...record, id: record.id });
        if (
          target ||
          !page.records.length ||
          count === result.size ||
          (page.pages > 0 && pageNum >= page.pages) ||
          page.records.length < page.pageSize
        )
          break;
      }
      if (!target) {
        const inherited = await context.http.request<IdentifiedRole[]>({
          path: '/iam.role/shared',
          query: { selectionKey: selection.value.key },
        });
        if (request !== revision) return;
        for (const role of inherited) if (!result.has(role.id)) result.set(role.id, role);
      }
      roles.value = Array.from(result.values());
      const requested = target && result.get(target.roleId);
      if (
        id !== undefined &&
        (!result.has(id) ||
          (target &&
            requested?.ownerScopeType !== 'platform' &&
            requested?.tenantId !== target.memberTenantId))
      ) {
        // Never substitute another editable role after a save or targeted refresh.
        compactList.value = true;
        return;
      }
      const first =
        result.get(id || '') ??
        roles.value.find(
          (r) => r.enabled !== false && !r.targetOrganizationId && !r.systemManaged && r.roleKind !== 'group',
        ) ??
        roles.value[0];
      if (first) {
        loading.value = false;
        await select(first, first.id === id ? wanted : undefined);
      } else compactList.value = true;
    } catch (cause) {
      if (request !== revision) return;
      error.value = true;
      presentPlatformError(cause, { language, source: 'role-management', phase: 'load' });
    } finally {
      if (request === revision) loading.value = false;
    }
  }
  async function refresh() {
    if (!(await discard())) return;
    const target = pendingTarget.value;
    if (target) await load(target.id, target.tab);
    else await load(current.value?.id, tab.value);
  }
  async function chooseRole(role: IdentifiedRole) {
    if (role.id === current.value?.id) {
      compactList.value = false;
      return;
    }
    if (!(await discard())) return;
    compactList.value = false;
    await select(role, tab.value);
  }
  async function chooseTab(key: string) {
    const next = tabs.value.find((item) => item.key === key)?.key;
    if (!next || tab.value === next || busy.value) return;
    if (!((next === 'permissions' || next === 'scopes') && permissionsTab.value)) {
      if (!(await discard())) return;
      if (dirty.value) reset();
    }
    tab.value = next;
  }
  async function applyScope() {
    const next = pendingScope.value;
    if (!next) return;
    pendingScope.value = undefined;
    if (next.key === selection.value?.key || !(await discard())) return;
    selection.value = next;
    filter.value = '';
    compactList.value = true;
    await load();
  }
  async function begin(mode: RoleFormMode) {
    if (!canCreate.value || (mode === 'copy' && !canCopy.value) || !(await discard())) return;
    if (mode === 'copy') {
      creating.value = {
        mode,
        record: { title: t('platform.role.copy-name', '{name} 副本', { name: current.value?.title }) },
      };
      return;
    }
    saving.value = true;
    try {
      const defaults = await scopedHttp().request<Role>({ path: '/iam.role/page-context/form-defaults' });
      creating.value = {
        mode,
        record: {
          ...defaults,
          enabled: true,
          roleKind: mode as RoleKind,
          assignmentType: 'employment',
          title: '',
        },
      };
    } catch (cause) {
      presentPlatformError(cause, { language, source: 'role-management', phase: 'load' });
    } finally {
      saving.value = false;
    }
  }
  async function save(operation: () => Promise<{ result: unknown; id?: string; tab?: RoleTab }>) {
    if (busy.value) return;
    saving.value = true;
    try {
      const created = !!creating.value;
      const receipt = await operation();
      creating.value = undefined;
      reviewing.value = false;
      if (!receipt.id || receipt.id !== current.value?.id) filter.value = '';
      compactList.value = !receipt.id;
      await handlePlatformActionSuccess(receipt.result, {
        language,
        source: 'role-management',
        phase: 'action',
        fallbackMessage: t('platform.role.saved', '角色已保存'),
      });
      await load(receipt.id ?? (created ? '' : undefined), receipt.tab);
    } catch (cause) {
      presentPlatformError(cause, { language, source: 'role-management', phase: 'action' });
    } finally {
      saving.value = false;
    }
  }
  function create() {
    const form = creating.value;
    const title = form?.record.title?.trim();
    if (!form || !title || !canCreate.value) return;
    return save(async () => {
      if (form.mode === 'copy') {
        const result = await client.copy(current.value!.id, title, current.value!.targetOrganizationId);
        return { result, id: typeof result === 'string' ? result : result.data };
      }
      const result = await crud().insert({ ...form.record, title });
      return { result, id: result.record.id };
    });
  }
  function savePermissions() {
    const diff = summary.value;
    const role = current.value;
    if (
      !diff?.dirty ||
      !role ||
      !canPermissions.value ||
      !editable.value ||
      diff.incomplete ||
      diff.invalid.length
    )
      return;
    return save(async () => ({
      result: await client.replacePermissionMatrix(role.id, diff.actions, diff.update),
      id: role.id,
      tab: tab.value,
    }));
  }
  async function saveSettings() {
    const role = current.value;
    if (!role || !settingsDirty.value || !settings.value.title?.trim() || !editable.value || !may('update'))
      return;
    if (
      (role.sharePolicy !== settings.value.sharePolicy ||
        role.memberRoleIds !== settings.value.memberRoleIds) &&
      !(await confirmAction(
        {
          title: t('platform.role.save-group-title', '确认更改角色配置？'),
          content:
            role.sharePolicy !== settings.value.sharePolicy && settings.value.sharePolicy === 'private'
              ? t(
                  'platform.role.withdraw',
                  '改为私有后，通过共享分配的任职将失效，其他机构的角色组会移除此角色。重新开放后需重新添加。独立分配和私有副本不受影响。',
                )
              : t(
                  'platform.role.save-group-help',
                  '可用范围或包含的角色发生变化，现有成员的权限可能随之变化。',
                ),
          okText: t('platform.role.save', '保存'),
        },
        language,
      ))
    )
      return;
    return save(async () => ({
      result: await crud().update(role.id, { ...settings.value, title: settings.value.title!.trim() }),
      id: role.id,
      tab: tab.value,
    }));
  }
  async function lifecycle(action: 'delete' | 'enable' | 'disable') {
    const role = current.value;
    if (!role || role.version == null || !editable.value || !may(action) || !(await discard())) return;
    const title =
      action === 'delete'
        ? t('platform.role.delete-title', '删除「{name}」？', { name: role.title })
        : action === 'disable'
          ? t('platform.role.disable-title', '停用「{name}」？', { name: role.title })
          : t('platform.role.enable-title', '启用「{name}」？', { name: role.title });
    if (
      !(await confirmAction(
        {
          title,
          content: t(
            'platform.role.lifecycle-help',
            '操作将影响通过该角色或角色组获得权限的成员。其他角色的授权仍可能生效。',
          ),
          danger: action !== 'enable',
        },
        language,
      ))
    )
      return;
    return save(async () => ({
      result: await crud()[action](role.id, { version: role.version! }),
      id: action === 'delete' ? undefined : role.id,
    }));
  }
  onMounted(() => void load(target?.roleId, target ? 'members' : undefined));
  onBeforeUnmount(() => {
    revision++;
  });
  return {
    t,
    client,
    roles,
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
    dirty,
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
    canPermissions,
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
  };
}
