import type {
  DataScopePolicy,
  RoleAuthorizationModule,
  RoleDataScopePolicyCatalog,
  RolePermissionAction,
  RolePermissionWorkspace,
  RoleScopeDefaults,
} from '@muyun/web-contracts';
import type { RolePermissionMatrixActionRequest } from './roleGrantClient';

export type ScopeKey = keyof RoleScopeDefaults;
export type Shortcut = 'read' | 'edit' | 'clear';
export interface PermissionRow extends RoleAuthorizationModule {
  depth: number;
  actions: RolePermissionAction[];
}
export interface PermissionDraft {
  roleId: string;
  version: number;
  catalog: RoleDataScopePolicyCatalog;
  moduleCatalogs: Map<string, RoleDataScopePolicyCatalog>;
  rows: PermissionRow[];
  defaults: Partial<RoleScopeDefaults>;
  originalDefaults: Partial<RoleScopeDefaults>;
  original: Map<string, RolePermissionAction>;
}

export function permissionKey(action: RolePermissionAction) {
  return [action.moduleAlias, action.permissionActionCode || action.actionCode].join(':');
}

export function defaultKey(action: RolePermissionAction): ScopeKey | undefined {
  switch (action.defaultScopeCategory) {
    case 'READ':
      return 'read';
    case 'UPDATE':
      return 'update';
    case 'DELETE':
      return 'delete';
    default:
      return undefined;
  }
}

export function resolvedScope(action: RolePermissionAction, defaults: Partial<RoleScopeDefaults>) {
  if (!action.granted || !action.dataAuth) return;
  if (action.dataScopePolicy !== 'roleDefault') return action.dataScopePolicy;
  const key = defaultKey(action);
  return key ? defaults[key] : undefined;
}

export function createPermissionDraft(workspace: RolePermissionWorkspace): PermissionDraft | undefined {
  if (!workspace.matrix || !workspace.catalog) return;
  const byModule = new Map(workspace.matrix.modules.map((m) => [m.moduleAlias, m.actions]));
  const original = new Map<string, RolePermissionAction>();
  const rows: PermissionRow[] = [];
  const modules = new Map(workspace.modules.map((m) => [m.moduleAlias, m]));
  const children = new Map<string, RoleAuthorizationModule[]>();
  for (const module of workspace.modules) {
    const parent = module.parentId && modules.get(module.parentId);
    const key = parent && parent.applicationAlias === module.applicationAlias ? parent.moduleAlias : '';
    if (!children.has(key)) children.set(key, []);
    children.get(key)!.push(module);
  }
  const visited = new Set<string>();
  function visit(module: RoleAuthorizationModule, depth: number) {
    if (visited.has(module.moduleAlias)) return;
    visited.add(module.moduleAlias);
    const actions = (byModule.get(module.moduleAlias) ?? []).map((a) => {
      original.set(permissionKey(a), { ...a });
      return { ...a };
    });
    if (actions.length) rows.push({ ...module, actions, depth });
    for (const child of children.get(module.moduleAlias) ?? []) visit(child, depth + 1);
  }
  for (const root of children.get('') ?? []) visit(root, 0);
  for (const module of workspace.modules) visit(module, 0);
  rows.sort((a, b) => (a.applicationAlias ?? '').localeCompare(b.applicationAlias ?? ''));
  return {
    roleId: workspace.roleId,
    version: workspace.version,
    catalog: workspace.catalog,
    moduleCatalogs: new Map(),
    rows,
    original,
    originalDefaults: { ...workspace.defaults },
    defaults: { ...workspace.defaults },
  };
}

export function setDefaultScope(draft: PermissionDraft, key: ScopeKey, value: unknown) {
  const match = draft.catalog.options.find((o) => o.code === value && o.allowedAsDefault);
  if (match) draft.defaults[key] = match.code as RoleScopeDefaults[ScopeKey];
}

export function isScopeException(action: RolePermissionAction) {
  return action.dataScopePolicy !== 'roleDefault' || action.tenantScopePolicy === 'allTenants';
}

export function restoreScope(action: RolePermissionAction) {
  action.tenantScopePolicy = 'currentTenant';
  changeScope(action, 'roleDefault');
}

export function changeScope(
  action: RolePermissionAction,
  policy?: DataScopePolicy,
  reference?: RoleDataScopePolicyCatalog['referenceDependencies'][number],
) {
  action.dataScopePolicy = policy;
  action.referenceFieldId = reference?.referenceFieldId;
  action.referenceActionCode = reference?.referenceActionCode;
}

export function setGranted(draft: PermissionDraft, action: RolePermissionAction, granted: boolean) {
  if (!!action.granted === granted) return;
  const original = draft.original.get(permissionKey(action));
  if (granted && original?.granted) {
    Object.assign(action, original);
    return;
  }
  action.granted = granted;
  // Disabled rows can contain old grants. Never restore stale cross-tenant or exception settings.
  action.tenantScopePolicy = 'currentTenant';
  changeScope(action, granted && action.dataAuth && defaultKey(action) ? 'roleDefault' : undefined);
}

export function applyShortcut(draft: PermissionDraft, rows: PermissionRow[], shortcut: Shortcut) {
  for (const row of rows) {
    for (const action of row.actions) {
      if (shortcut === 'clear') setGranted(draft, action, false);
      else if (
        !action.sensitive &&
        (action.shortcut === 'read' || (shortcut === 'edit' && action.shortcut === 'edit'))
      ) {
        setGranted(draft, action, true);
      }
    }
  }
}

export function validScope(action: RolePermissionAction, draft: PermissionDraft) {
  if (!action.granted || !action.dataAuth) return true;
  if (action.dataScopePolicy === 'referenceDependency')
    return !!(action.referenceFieldId && action.referenceActionCode);
  const scope = resolvedScope(action, draft.defaults);
  return !!scope && draft.catalog.options.some((o) => o.code === scope && o.allowedAsDefault);
}

function command(action: RolePermissionAction): RolePermissionMatrixActionRequest {
  const request: RolePermissionMatrixActionRequest = {
    moduleAlias: action.moduleAlias,
    actionCode: action.actionCode,
    granted: !!action.granted,
  };
  if (action.granted) {
    request.tenantScopePolicy = action.tenantScopePolicy ?? 'currentTenant';
    if (action.dataAuth) request.dataScopePolicy = action.dataScopePolicy;
    if (request.dataScopePolicy === 'referenceDependency') {
      request.referenceFieldId = action.referenceFieldId;
      request.referenceActionCode = action.referenceActionCode;
    }
  }
  return request;
}

function sameGrant(action: RolePermissionAction, before: RolePermissionAction) {
  if (!action.granted || !before.granted) return !!action.granted === !!before.granted;
  if ((action.tenantScopePolicy ?? 'currentTenant') !== (before.tenantScopePolicy ?? 'currentTenant'))
    return false;
  if (!action.dataAuth) return true;
  return (
    action.dataScopePolicy === before.dataScopePolicy &&
    (action.dataScopePolicy !== 'referenceDependency' ||
      (action.referenceFieldId === before.referenceFieldId &&
        action.referenceActionCode === before.referenceActionCode))
  );
}

export const scopeKeys: ScopeKey[] = ['read', 'update', 'delete'];

export function summarizePermissions(draft: PermissionDraft) {
  const defaults = scopeKeys.filter((k) => draft.defaults[k] !== draft.originalDefaults[k]);
  const changes: { row: PermissionRow; action: RolePermissionAction; before: RolePermissionAction }[] = [];
  const modules = new Set<string>();
  const inheritedModules: { row: PermissionRow; actions: RolePermissionAction[] }[] = [];
  const invalid: RolePermissionAction[] = [];
  let added = 0,
    removed = 0,
    inherited = 0,
    granted = 0;
  let sensitive = false;
  for (const row of draft.rows) {
    const following: RolePermissionAction[] = [];
    for (const action of row.actions) {
      const before = draft.original.get(permissionKey(action))!;
      if (action.granted) granted++;
      if (!validScope(action, draft)) invalid.push(action);
      const key = defaultKey(action);
      const inheritsChange = !!(
        action.granted &&
        action.dataScopePolicy === 'roleDefault' &&
        key &&
        defaults.includes(key)
      );
      const same = sameGrant(action, before);
      if (inheritsChange) {
        sensitive = true;
        // Direct edits already have a before/after line. Only count unchanged grants as indirect effects.
        if (same) {
          modules.add(row.moduleAlias);
          following.push(action);
          inherited++;
        }
      }
      if (same) continue;
      modules.add(row.moduleAlias);
      changes.push({ row, action, before });
      if (!before.granted) added++;
      else if (!action.granted) removed++;
      if (
        action.granted &&
        (action.sensitive ||
          action.tenantScopePolicy === 'allTenants' ||
          (action.dataAuth && (before.granted || resolvedScope(action, draft.defaults) === 'all')))
      )
        sensitive = true;
    }
    if (following.length) inheritedModules.push({ row, actions: following });
  }
  const incomplete = !!defaults.length && !scopeKeys.every((k) => draft.defaults[k]);
  return {
    changes,
    defaults,
    modules,
    inheritedModules,
    invalid,
    granted,
    added,
    removed,
    inherited,
    incomplete,
    modified: changes.length - added - removed,
    dirty: !!(changes.length || defaults.length),
    sensitive,
    actions: changes.map(({ action }) => command(action)),
    update: {
      version: draft.version,
      ...(defaults.length && !incomplete ? { defaults: { ...draft.defaults } as RoleScopeDefaults } : {}),
    },
  };
}
export type PermissionSummary = ReturnType<typeof summarizePermissions>;
