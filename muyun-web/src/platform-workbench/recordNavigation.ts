import type { MenuRecord, MenuTreeNode } from '@muyun/web-contracts';
import {
  getMenuNavigationTarget,
  moduleDetailRecordId,
  pageDescriptorToUrl,
  resolvePageDescriptor,
  tryPageDescriptorFromUrl,
  type PageDescriptorResolveOptions,
} from './menuNavigation';

// A direct detail may reuse an unambiguous list title, never the menu's scope or tab identity.
export function recordListMenu(nodes: MenuTreeNode[], moduleAlias: string): MenuRecord | undefined {
  return uniqueMenu(nodes, (menu) => {
    const target = getMenuNavigationTarget(menu);
    return (
      target?.menuType === 'module' &&
      target.moduleAlias === moduleAlias &&
      (target.pageMode ?? 'LIST') === 'LIST'
    );
  });
}
function uniqueMenu(nodes: MenuTreeNode[], matchesMenu: (menu: MenuRecord) => boolean) {
  const matches: MenuRecord[] = [];
  function visit(items: MenuTreeNode[]) {
    for (const { record, children } of items) {
      if (record.enabled === false) continue;
      if (matchesMenu(record)) matches.push(record);
      visit(children);
    }
  }
  visit(nodes);
  return matches.length === 1 ? matches[0] : undefined;
}

// Only offer direct links for routes that the owning workbench can restore without menu state.
export function moduleRecordDescriptor(
  moduleAlias: string,
  recordId: string,
  options?: PageDescriptorResolveOptions,
) {
  if (!moduleAlias || !recordId) return;
  if (
    !/^[^.]+\.[^.]+$/.test(moduleAlias) &&
    !Object.values(options?.dynamicModuleRoutes ?? {}).includes(moduleAlias)
  )
    return;
  const descriptor = resolvePageDescriptor(
    { menuType: 'module', openMode: 'tab', moduleAlias, pageMode: 'DETAIL', query: { recordId } },
    options,
  );
  if (descriptor.pageType !== 'dynamic-module') return;
  const restored = tryPageDescriptorFromUrl(pageDescriptorToUrl(descriptor, options), options);
  if (
    restored?.pageType !== 'dynamic-module' ||
    restored.target.moduleAlias !== moduleAlias ||
    moduleDetailRecordId(restored) !== recordId
  )
    return;
  return { ...descriptor, tabPolicy: { ...descriptor.tabPolicy, identity: 'by-params' as const } };
}

// Do not import the link's tenant, menu, templates or any other query options.
export function parseModuleRecordLink(text: string, options?: PageDescriptorResolveOptions, base = '') {
  if (!/^(?:https?:\/\/|\/(?!\/))/i.test(text)) return;
  let url: URL;
  try {
    url = new URL(text, window.location.origin);
  } catch {
    return;
  }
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
  if (!url.pathname.startsWith(base + '/')) return;
  const page = tryPageDescriptorFromUrl(url.pathname.slice(base.length) + url.search, options);
  if (page?.pageType !== 'dynamic-module') return;
  const id = moduleDetailRecordId(page);
  if (id && moduleRecordDescriptor(page.target.moduleAlias, id, options))
    return { id, moduleAlias: page.target.moduleAlias };
}

export function createWorkbenchRecordNavigation(
  menus: () => MenuTreeNode[],
  options: () => PageDescriptorResolveOptions,
  workbenchBase: () => string = () => '/',
) {
  // Internal routes never contain the browser history base.
  function base() {
    const path = workbenchBase()
      .trim()
      .replace(/^\/+|\/+$/g, '');
    return path ? '/' + path : '';
  }
  function standardList(moduleAlias: string) {
    const menu = recordListMenu(menus(), moduleAlias);
    if (
      !menu ||
      menu.entryParamsJson ||
      menu.defaultQueryTemplateId ||
      options().businessModuleRoutes?.[moduleAlias]
    )
      return;
    return menu;
  }
  return {
    workspaceMenu(moduleAlias: string, route: string) {
      return uniqueMenu(menus(), (record) => {
        const target = getMenuNavigationTarget(record);
        return (
          target?.menuType === 'route' &&
          target.openMode === 'tab' &&
          target.moduleAlias === moduleAlias &&
          target.route === route &&
          !target.routeOverride &&
          !target.entryParamsJson
        );
      });
    },
    detail(moduleAlias: string, recordId: string) {
      if (!standardList(moduleAlias)) return;
      return moduleRecordDescriptor(moduleAlias, recordId, options());
    },
    link(moduleAlias: string, recordId: string) {
      const routes = options();
      const page = moduleRecordDescriptor(moduleAlias, recordId, routes);
      if (!page || typeof window === 'undefined') return;
      const url = new URL(base() + pageDescriptorToUrl(page, routes), window.location.origin);
      if (url.origin === window.location.origin) return url.href;
    },
    parse(text: string) {
      return parseModuleRecordLink(text, options(), base());
    },
    // A scoped menu cannot be used as permission to browse an unscoped business list.
    standardList,
  };
}
