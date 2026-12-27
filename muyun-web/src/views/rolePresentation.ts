import type { LanguageContext } from '@muyun/web-core';
import type {
  DataScopePolicy,
  Role,
  RoleAuthorizationModule,
  RolePermissionAction,
  RoleScopeDefaults,
  RoleDataScopePolicyCatalog,
} from '@muyun/web-contracts';
import { resolvedScope, type PermissionSummary } from './rolePermissionDraft';

/** Resolve names against the whole catalog so filtering never changes which module a label identifies. */
export function permissionModuleLabels(modules: RoleAuthorizationModule[]) {
  const counts = new Map<string, number>();
  const labels = new Map<string, { title: string; full: string }>();
  for (const m of modules) {
    const title = m.title || m.moduleAlias;
    const full = [m.applicationTitle, title].filter(Boolean).join(' / ');
    labels.set(m.moduleAlias, { title, full });
    for (const key of new Set([title, full])) counts.set(key, (counts.get(key) ?? 0) + 1);
  }
  return (alias: string, includeApp = false) => {
    const entry = labels.get(alias);
    if (!entry) return alias;
    if (!includeApp && counts.get(entry.title) === 1) return entry.title;
    return counts.get(entry.full) === 1 ? entry.full : [entry.full, alias].join(' · ');
  };
}

export function rolePresentation(language: LanguageContext) {
  const t = language.t;
  const scopeTitle = (scope?: DataScopePolicy) => {
    switch (scope) {
      case 'all':
        return t('platform.role.all-data', '授权范围内的全部数据');
      case 'owner':
        return t('platform.role.owner', '本人归属');
      case 'assignee':
        return t('platform.role.assignee', '本人负责');
      case 'member':
        return t('platform.role.member', '本人参与');
      case 'organization':
        return t('platform.role.org', '本机构');
      case 'organizationAndChildren':
        return t('platform.role.org-tree', '本机构及下级');
      case 'department':
        return t('platform.role.dept', '本部门');
      case 'departmentAndChildren':
        return t('platform.role.dept-tree', '本部门及下级');
      case 'referenceDependency':
        return t('platform.role.reference', '跟随关联记录');
      case 'roleDefault':
        return t('platform.role.inherit', '使用角色默认范围');
      case 'none':
        return t('platform.role.none', '无可用范围');
      default:
        return t('platform.role.missing', '待设置');
    }
  };
  const scopeLabel = (
    action: RolePermissionAction,
    defaults: Partial<RoleScopeDefaults>,
    catalog?: RoleDataScopePolicyCatalog,
    compact = false,
  ) => {
    if (!action.granted || !action.dataAuth) return '';
    const scope = resolvedScope(action, defaults);
    const dependency =
      scope === 'referenceDependency'
        ? catalog?.referenceDependencies.find(
            (entry) =>
              entry.referenceFieldId === action.referenceFieldId &&
              entry.referenceActionCode === action.referenceActionCode,
          )
        : undefined;
    const name = dependency
      ? [dependency.title, dependency.targetModuleTitle, dependency.referenceActionTitle].join(' · ')
      : scope === 'all' && action.tenantScopePolicy === 'allTenants'
        ? t('platform.role.all-records', '全部数据')
        : scopeTitle(scope);
    const label =
      action.dataScopePolicy === 'roleDefault' && (!compact || action.tenantScopePolicy === 'allTenants')
        ? t('platform.role.inherited', '{scope} · 默认', { scope: name })
        : name;
    if (action.tenantScopePolicy === 'allTenants')
      return t('platform.role.cross-tenant', '{scope} · 跨租户', { scope: label });
    if (action.dataScopePolicy === 'roleDefault') return label;
    if (!action.dataScopePolicy || action.dataScopePolicy === 'none') return name;
    return t('platform.role.override', '{scope} · 单独设置', { scope: name });
  };
  function assignment(role: Role) {
    return role.assignmentType === 'account'
      ? t('platform.role.by-account', '按账号分配')
      : t('platform.role.by-job', '按任职分配');
  }
  function actionTitle(action: RolePermissionAction) {
    const title = action.title || action.actionCode;
    return action.titleKey ? t(action.titleKey, title) : title;
  }
  function defaultFields() {
    return {
      read: t('platform.role.read-default', '读取范围'),
      update: t('platform.role.update-default', '编辑范围'),
      delete: t('platform.role.delete-default', '删除范围'),
    };
  }
  function changesLabel(summary: PermissionSummary) {
    return [
      summary.added && t('platform.role.added-count', '新增授权 {count} 项', { count: summary.added }),
      summary.removed && t('platform.role.removed-count', '撤销授权 {count} 项', { count: summary.removed }),
      summary.modified &&
        t('platform.role.modified-count', '调整动作范围 {count} 项', { count: summary.modified }),
      summary.defaults.length &&
        t('platform.role.defaults-count', '调整默认范围 {count} 项', { count: summary.defaults.length }),
      summary.inherited &&
        t('platform.role.inherited-count', '另有 {count} 项原有授权随之变化', { count: summary.inherited }),
    ]
      .filter(Boolean)
      .join(' · ');
  }
  return { actionTitle, assignment, defaultFields, scopeTitle, scopeLabel, changesLabel };
}
