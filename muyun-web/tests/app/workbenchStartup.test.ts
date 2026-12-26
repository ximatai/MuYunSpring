import { assert, it } from 'vitest';
import { AppError } from '@/web-core/errors';
import type { CurrentUser, MenuRecord, MenuTab, MenuTreeNode } from '@muyun/web-contracts';
import {
  activeTabUrlOf,
  arrangeLockedMenuTabs,
  closeMenuTab,
  closeMenuTabs,
  loadWorkbenchStartupState,
  openDirectTab,
  openMenuTab,
  removeLockedMenuTabs,
  reorderMenuTabs,
  renameWorkbenchTab,
  restoreLockedWorkbenchTabs,
  restoreSessionWorkbenchTabs,
  restoreWorkbenchStartupStateFromUrl,
  updateLockedMenuTabs,
} from '@/app/workbenchStartup.ts';
import {
  createMenuTab,
  findFirstNavigationMenu,
  getMenuNavigationTarget,
  pageDescriptorToUrl,
  resolvePageDescriptor,
} from '@/platform-workbench/menuNavigation.ts';
import { presentWorkbenchRealtimeStatus } from '@/platform-workbench/realtimeStatus.ts';
import {
  configureWorkspaceViewContributions,
  createWorkspaceViewDescriptor,
  requestsWorkspaceView,
  resolveWorkspaceView,
} from '@/platform-workbench/workspaceViews.ts';

it('workbench realtime status presents transport state without claiming platform health', () => {
  assert.deepEqual(presentWorkbenchRealtimeStatus('connected'), {
    label: '实时连接正常',
    title: '与平台实时服务连接正常',
    tone: 'connected',
  });
  assert.deepEqual(presentWorkbenchRealtimeStatus('connecting'), {
    label: '实时连接中',
    title: '正在连接平台实时服务',
    tone: 'connecting',
  });
  assert.deepEqual(presentWorkbenchRealtimeStatus('disconnected'), {
    label: '实时连接已断开',
    title: '与平台实时服务的连接已断开，正在等待恢复',
    tone: 'disconnected',
  });
  assert.equal(presentWorkbenchRealtimeStatus('unavailable'), undefined);
});

const currentUser: CurrentUser = {
  userId: 'user-1',
  system: false,
};

it('restores record detail URLs into distinct tabs and reuses the addressed record', () => {
  const state = { session: { currentUser }, menus: [] };
  const northUrl = '/demo/inspection?mode=detail&recordId=north';
  const southUrl = '/demo/inspection?mode=detail&recordId=south';
  const north = restoreWorkbenchStartupStateFromUrl(state, northUrl);
  const south = restoreWorkbenchStartupStateFromUrl(north, southUrl);
  const reopened = restoreWorkbenchStartupStateFromUrl(south, northUrl);

  assert.equal(reopened.tabs?.length, 2);
  assert.notEqual(north.activeTabKey, south.activeTabKey);
  assert.equal(reopened.activeTabKey, north.activeTabKey);
  assert.equal(activeTabUrlOf(reopened), northUrl);
  const independent = restoreWorkbenchStartupStateFromUrl(reopened, northUrl, {}, true);
  assert.equal(independent.tabs?.length, 3);
  assert.notEqual(independent.activeTabKey, north.activeTabKey);
  assert.equal(activeTabUrlOf(independent), northUrl);
});

const menus: MenuTreeNode[] = [
  {
    record: {
      id: 'root',
      schemeId: 'default',
      title: 'Root',
    },
    children: [
      {
        record: {
          id: 'nested',
          schemeId: 'default',
          parentId: 'root',
          title: 'Nested',
        },
        children: [
          {
            record: {
              id: 'metadata',
              schemeId: 'default',
              parentId: 'nested',
              title: 'Metadata',
              entryType: 'route',
              openMode: 'tab',
              moduleAlias: 'platform.metadata',
              route: '/platform/metadata',
            },
            children: [],
          },
        ],
      },
    ],
  },
  {
    record: {
      id: 'runtime',
      schemeId: 'default',
      title: 'Runtime',
      entryType: 'module',
      openMode: 'tab',
      moduleAlias: 'platform.runtime',
      pageMode: 'LIST',
      defaultUiConfigId: 'runtime-list-v1',
    },
    children: [],
  },
  {
    record: {
      id: 'metadata-shortcut',
      schemeId: 'default',
      title: 'Metadata Shortcut',
      entryType: 'route',
      openMode: 'tab',
      moduleAlias: 'platform.metadata',
      route: '/platform/metadata',
    },
    children: [],
  },
];

const platformAdminMenus: MenuTreeNode[] = [
  {
    record: {
      id: 'platform.menu.group.platform',
      schemeId: 'platform.menu_scheme.admin',
      parentId: 'ROOT',
      title: '平台管理',
      enabled: true,
      sortOrder: 10,
    },
    children: [
      {
        record: {
          id: 'platform.menu.group.config',
          schemeId: 'platform.menu_scheme.admin',
          parentId: 'platform.menu.group.platform',
          title: '平台配置与低代码运维',
          enabled: true,
          sortOrder: 10,
        },
        children: [
          {
            record: {
              id: 'platform.menu.module.platform.application',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.config',
              title: '应用管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'platform.application',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 10,
            },
            children: [],
          },
          {
            record: {
              id: 'platform.menu.module.platform.module',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.config',
              title: '模块管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'platform.module',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 20,
            },
            children: [],
          },
          {
            record: {
              id: 'platform.menu.module.platform.dictionary_category',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.config',
              title: '字典管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'platform.dictionary_category',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 50,
            },
            children: [],
          },
        ],
      },
      {
        record: {
          id: 'platform.menu.group.identity',
          schemeId: 'platform.menu_scheme.admin',
          parentId: 'platform.menu.group.platform',
          title: '组织与权限',
          enabled: true,
          sortOrder: 20,
        },
        children: [
          {
            record: {
              id: 'platform.menu.module.iam.tenant',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.identity',
              title: '租户管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'iam.tenant',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 10,
            },
            children: [],
          },
          {
            record: {
              id: 'platform.menu.module.iam.employee',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.identity',
              title: '职员管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'iam.employee',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 50,
            },
            children: [],
          },
          {
            record: {
              id: 'platform.menu.module.iam.role',
              schemeId: 'platform.menu_scheme.admin',
              parentId: 'platform.menu.group.identity',
              title: '角色管理',
              entryType: 'module',
              openMode: 'tab',
              moduleAlias: 'iam.role',
              pageMode: 'LIST',
              enabled: true,
              sortOrder: 70,
            },
            children: [],
          },
        ],
      },
      {
        record: {
          id: 'platform.menu.group.ops',
          schemeId: 'platform.menu_scheme.admin',
          parentId: 'platform.menu.group.platform',
          title: '平台运行运维',
          enabled: true,
          sortOrder: 30,
        },
        children: [],
      },
    ],
  },
];

function platformRouteTargetOf(tab: MenuTab | undefined) {
  const descriptor = tab?.pageDescriptor;
  if (!descriptor || descriptor.pageType !== 'platform-route') {
    throw new Error('Expected a platform route tab.');
  }
  return descriptor.target;
}

function businessRouteTargetOf(tab: MenuTab | undefined) {
  const descriptor = tab?.pageDescriptor;
  if (!descriptor || descriptor.pageType !== 'business-route') {
    throw new Error('Expected a business route tab.');
  }
  return descriptor.target;
}

it('loadWorkbenchStartupState creates the first available navigation tab', async () => {
  const state = await loadWorkbenchStartupState({
    sessionClient: {
      current: async () => currentUser,
    },
    menuClient: {
      mine: async () => ({ records: menus }),
    },
  });

  assert.equal(state.session.currentUser.userId, 'user-1');
  assert.equal(state.activeTabKey, 'menu:metadata');
  assert.deepEqual(
    state.tabs?.map((tab) => tab.key),
    ['menu:metadata'],
  );
});

it('loads tenant branding with the workbench session when the client supports it', async () => {
  const state = await loadWorkbenchStartupState({
    sessionClient: {
      current: async () => currentUser,
      tenantBranding: async () => ({ lightLogo: 'data:image/png;base64,bGlnaHQ=' }),
    },
    menuClient: {
      mine: async () => ({ records: menus }),
    },
  });

  assert.equal(state.session.tenantBranding?.lightLogo, 'data:image/png;base64,bGlnaHQ=');
});

it('continues workbench startup with the default mark when tenant branding is unavailable', async () => {
  const state = await loadWorkbenchStartupState({
    sessionClient: {
      current: async () => currentUser,
      tenantBranding: async () => Promise.reject(new Error('temporary branding outage')),
    },
    menuClient: {
      mine: async () => ({ records: menus }),
    },
  });

  assert.equal(state.session.tenantBranding, undefined);
  assert.equal(state.activeTabKey, 'menu:metadata');
});

it.each([404, 500])(
  'separates an absent theme endpoint from a policy request failure (%s)',
  async (status) => {
    const state = await loadWorkbenchStartupState({
      sessionClient: {
        current: async () => currentUser,
        workbenchThemePolicy: async () => {
          throw new AppError('theme request failed', { status });
        },
      },
      menuClient: { mine: async () => ({ records: menus }) },
    });
    assert.equal(state.session.workbenchThemePolicy, undefined);
    assert.equal(state.session.workbenchThemePolicyUnavailable, status === 500 ? true : undefined);
  },
);

it('loadWorkbenchStartupState skips disabled navigation menus', async () => {
  const state = await loadWorkbenchStartupState({
    sessionClient: {
      current: async () => currentUser,
    },
    menuClient: {
      mine: async () => ({
        records: [
          {
            record: {
              id: 'disabled-runtime',
              schemeId: 'default',
              title: 'Disabled Runtime',
              openMode: 'tab',
              moduleAlias: 'platform.runtime',
              enabled: false,
            },
            children: [],
          },
          ...menus,
        ],
      }),
    },
  });

  assert.equal(state.activeTabKey, 'menu:metadata');
  assert.deepEqual(
    state.tabs?.map((tab) => tab.key),
    ['menu:metadata'],
  );
});

it('loadWorkbenchStartupState skips window navigation menus for the initial tab', async () => {
  const state = await loadWorkbenchStartupState({
    sessionClient: {
      current: async () => currentUser,
    },
    menuClient: {
      mine: async () => ({
        records: [
          {
            record: {
              id: 'external-bi',
              schemeId: 'default',
              title: 'External BI',
              openMode: 'window',
              externalUrl: 'https://bi.example.com/report',
            },
            children: [],
          },
          ...menus,
        ],
      }),
    },
  });

  assert.equal(state.activeTabKey, 'menu:metadata');
  assert.deepEqual(
    state.tabs?.map((tab) => tab.key),
    ['menu:metadata'],
  );
});

it('loadWorkbenchStartupState accepts backend initialized platform admin menus', async () => {
  const state = await loadWorkbenchStartupState(
    {
      sessionClient: {
        current: async () => ({
          userId: 'platform.user.super_admin',
          username: 'admin',
          system: true,
        }),
      },
      menuClient: {
        mine: async () => ({ records: platformAdminMenus }),
      },
    },
    {
      businessModuleRoutes: {
        'iam.tenant': '/iam/tenants',
      },
    },
  );

  assert.equal(state.activeTabKey, 'menu:platform.menu.module.platform.application');
  assert.equal(state.tabs?.[0]?.title, '应用管理');
  assert.deepEqual(state.tabs?.[0]?.target, {
    menuId: 'platform.menu.module.platform.application',
    menuType: 'module',
    openMode: 'tab',
    moduleAlias: 'platform.application',
    pageMode: 'LIST',
    defaultUiConfigId: undefined,
    defaultQueryTemplateId: undefined,
    entryParamsJson: undefined,
  });
  assert.equal(state.tabs?.[0]?.pageDescriptor?.pageType, 'dynamic-module');
  assert.deepEqual(state.tabs?.[0]?.pageDescriptor?.target, {
    moduleAlias: 'platform.application',
    pageMode: 'LIST',
    defaultUiConfigId: undefined,
    defaultQueryTemplateId: undefined,
  });
});

it('loadWorkbenchStartupState resolves backend tenant module menu to business route', async () => {
  const state = await loadWorkbenchStartupState(
    {
      sessionClient: {
        current: async () => ({
          userId: 'platform.user.super_admin',
          username: 'admin',
          system: true,
        }),
      },
      menuClient: {
        mine: async () => ({
          records: [platformAdminMenus[0].children[1].children[0]],
        }),
      },
    },
    {
      businessModuleRoutes: {
        'iam.tenant': '/iam/tenants',
      },
    },
  );

  assert.equal(state.activeTabKey, 'menu:platform.menu.module.iam.tenant');
  assert.equal(state.tabs?.[0]?.title, '租户管理');
  assert.equal(state.tabs?.[0]?.pageDescriptor?.pageType, 'business-route');
  const tenantTarget = businessRouteTargetOf(state.tabs?.[0]);
  assert.equal(tenantTarget.route, '/iam/tenants');
  assert.equal(tenantTarget.moduleAlias, 'iam.tenant');
  assert.match(String(tenantTarget.query?.InstanceKey ?? ''), /^[0-9a-f-]{36}$/i);
});

it('openMenuTab reuses an existing tab instead of duplicating it', () => {
  const metadata = menus[0].children[0].children[0].record;
  const runtime = menus[1].record;
  const metadataTarget = getMenuNavigationTarget(metadata);
  const runtimeTarget = getMenuNavigationTarget(runtime);

  assert.ok(metadataTarget);
  assert.ok(runtimeTarget);

  const first = openMenuTab([], metadata, metadataTarget);
  const duplicate = openMenuTab(first.tabs, metadata, metadataTarget);
  const second = openMenuTab(duplicate.tabs, runtime, runtimeTarget);

  assert.equal(duplicate.tabs.length, 1);
  assert.equal(duplicate.activeTabKey, 'menu:metadata');
  assert.deepEqual(
    second.tabs.map((tab) => tab.key),
    ['menu:metadata', 'menu:runtime'],
  );
});

it('openMenuTab repairs a direct tab with the selected menu title without replacing its page instance', () => {
  const tenant = platformAdminMenus[0].children[1].children[0].record;
  const target = getMenuNavigationTarget(tenant);
  assert.ok(target);

  const direct = openDirectTab([], {
    pageType: 'dynamic-module',
    openMode: 'dynamic-runner',
    hostType: 'module-page-host',
    menuId: tenant.id,
    target: { moduleAlias: 'iam.tenant', pageMode: 'LIST' },
    params: { InstanceKey: 'tenant-page-instance' },
    tabPolicy: { identity: 'by-menu', closable: true, cacheable: true },
  });
  const repaired = openMenuTab(direct.tabs, tenant, target);

  assert.equal(repaired.tabs.length, 1);
  assert.equal(repaired.tabs[0]?.title, '租户管理');
  assert.equal(repaired.tabs[0]?.instanceKey, 'tenant-page-instance');
  assert.equal(repaired.tabs[0]?.pageDescriptor?.title, '租户管理');
  assert.equal(repaired.tabs[0]?.fullPath, '/iam/tenant');
});

it('closeMenuTab keeps active tab when closing an inactive tab', () => {
  const tabs = [
    {
      key: 'ROUTE:metadata',
      title: 'Metadata',
      target: getMenuNavigationTarget(menus[0].children[0].children[0].record),
    },
    { key: 'ROUTE:runtime', title: 'Runtime', target: getMenuNavigationTarget(menus[1].record) },
  ];

  const result = closeMenuTab(tabs, 'ROUTE:runtime', 'ROUTE:metadata');

  assert.equal(result.activeTabKey, 'ROUTE:runtime');
  assert.deepEqual(
    result.tabs.map((tab) => tab.key),
    ['ROUTE:runtime'],
  );
});

it('reorderMenuTabs only reorders the current session tab array', () => {
  const tabs = [
    { key: 'A', title: 'A' },
    { key: 'B', title: 'B' },
    { key: 'C', title: 'C' },
  ];

  assert.deepEqual(
    reorderMenuTabs(tabs, ['C', 'A', 'B']).map((tab) => tab.key),
    ['C', 'A', 'B'],
  );
  assert.strictEqual(reorderMenuTabs(tabs, ['A', 'C']), tabs);
});

it('closeMenuTab activates the neighboring tab when closing the active tab', () => {
  const tabs: MenuTab[] = [
    { key: 'A', title: 'A', target: { menuId: 'a', menuType: 'route', openMode: 'tab', route: '/a' } },
    { key: 'B', title: 'B', target: { menuId: 'b', menuType: 'route', openMode: 'tab', route: '/b' } },
    { key: 'C', title: 'C', target: { menuId: 'c', menuType: 'route', openMode: 'tab', route: '/c' } },
  ];

  const middle = closeMenuTab(tabs, 'B', 'B');
  const last = closeMenuTab(tabs, 'C', 'C');

  assert.equal(middle.activeTabKey, 'C');
  assert.equal(last.activeTabKey, 'B');
});

it('closeMenuTabs keeps non-closable tabs and chooses the nearest remaining active tab', () => {
  const tabs = [
    { key: 'home', title: '首页', closable: false },
    { key: 'A', title: 'A', closable: true },
    { key: 'B', title: 'B', closable: true },
    { key: 'C', title: 'C', closable: true },
  ];

  assert.deepEqual(closeMenuTabs(tabs, 'B', ['home', 'A', 'B']), {
    tabs: [
      { key: 'home', title: '首页', closable: false },
      { key: 'C', title: 'C', closable: true },
    ],
    activeTabKey: 'C',
  });
});

it('keeps persisted locked tabs on the left and preserves their own ordering', () => {
  const tabs = [
    { key: 'A', title: 'A' },
    { key: 'B', title: 'B' },
    { key: 'C', title: 'C' },
  ];
  const locked = updateLockedMenuTabs([], tabs[1]);
  const lockedInOrder = updateLockedMenuTabs(locked, tabs[0]);

  assert.deepEqual(
    arrangeLockedMenuTabs(tabs, lockedInOrder).map((tab) => tab.key),
    ['B', 'A', 'C'],
  );
  assert.deepEqual(
    arrangeLockedMenuTabs([{ key: 'C', title: 'C' }], lockedInOrder, false).map((tab) => tab.key),
    ['C'],
  );
  assert.deepEqual(
    reorderMenuTabs(tabs, ['C', 'B', 'A'], ['B']).map((tab) => tab.key),
    ['B', 'C', 'A'],
  );
  assert.deepEqual(
    removeLockedMenuTabs(lockedInOrder, ['B']).map((tab) => tab.key),
    ['A'],
  );
});

it('uses rebuilt locked menu facts to repair a shared URL tab while preserving its page instance', () => {
  const tenant = platformAdminMenus[0].children[1].children[0].record;
  const target = getMenuNavigationTarget(tenant);
  assert.ok(target);
  const lockedTab = createMenuTab(tenant, target);
  const sharedUrlTab = openDirectTab([], {
    pageType: 'dynamic-module',
    openMode: 'dynamic-runner',
    hostType: 'module-page-host',
    menuId: tenant.id,
    target: { moduleAlias: 'iam.tenant', pageMode: 'LIST' },
    params: { InstanceKey: 'shared-tenant-instance' },
    tabPolicy: { identity: 'by-menu', closable: true, cacheable: true },
  }).tabs;

  const arranged = arrangeLockedMenuTabs(sharedUrlTab, [lockedTab]);

  assert.equal(arranged[0]?.title, '租户管理');
  assert.equal(arranged[0]?.instanceKey, 'shared-tenant-instance');
  assert.equal(arranged[0]?.pageDescriptor?.title, '租户管理');
});

it('restores locked tabs only when their tab menu remains visible to the current account', () => {
  const available = restoreLockedWorkbenchTabs(
    [
      {
        key: 'menu:metadata',
        title: '旧名称',
        target: { menuId: 'metadata', menuType: 'route', openMode: 'tab', route: '/old' },
      },
      {
        key: 'menu:revoked',
        title: '已撤销',
        target: { menuId: 'revoked', menuType: 'route', openMode: 'tab', route: '/revoked' },
      },
    ],
    menus,
  );

  assert.deepEqual(
    available.map((tab) => [tab.key, tab.title, tab.target?.menuId]),
    [['menu:metadata', 'Metadata', 'metadata']],
  );
});

it('restores a direct in-app tab from the browser session while excluding external targets', () => {
  const restored = restoreSessionWorkbenchTabs(
    [
      {
        key: 'dynamic-module:iam.user:recordId=user-1',
        title: '用户详情',
        pageDescriptor: {
          pageType: 'dynamic-module',
          openMode: 'dynamic-runner',
          hostType: 'module-page-host',
          target: { moduleAlias: 'iam.user', pageMode: 'DETAIL' },
          params: { recordId: 'user-1' },
          tabPolicy: { identity: 'by-params', closable: true, cacheable: true },
        },
      },
      {
        key: 'external',
        title: '外部页面',
        pageDescriptor: {
          pageType: 'remote-url',
          openMode: 'iframe',
          hostType: 'external-page-host',
          target: { url: 'https://example.com' },
          params: {},
          tabPolicy: { identity: 'by-target', closable: true, cacheable: false },
        },
      },
    ],
    menus,
  );

  assert.deepEqual(
    restored.map((tab) => tab.title),
    ['用户详情'],
  );
  assert.equal(restored[0]?.pageDescriptor?.target.moduleAlias, 'iam.user');
});

it('restores a locked registered workspace view without trusting its stale title', () => {
  const deviceView = {
    type: 'mr.device.detail',
    route: '/_workspace/mr.device.detail',
    moduleAlias: 'mr.device',
    component: { template: '<div />' },
    presentations: ['tab'] as const,
    titleOf: ({ recordId }: { recordId: string }) => `设备 ${recordId}`,
    parse: (query: Record<string, unknown>) =>
      typeof query.recordId === 'string' ? { recordId: query.recordId } : undefined,
  };
  configureWorkspaceViewContributions('locked-tab-test', [deviceView]);
  try {
    const descriptor = createWorkspaceViewDescriptor(deviceView, { recordId: 'device-1' }, 'tab', '过期标题');
    const restored = restoreLockedWorkbenchTabs(
      [{ key: 'stale-key', title: '旧标题', pageDescriptor: descriptor }],
      menus,
    );

    assert.deepEqual(
      restored.map((tab) => [tab.key, tab.title]),
      [
        [
          'business-route:/_workspace/mr.device.detail:recordId=device-1&workspacePresentation=tab&workspaceView=mr.device.detail',
          '设备 device-1',
        ],
      ],
    );
  } finally {
    configureWorkspaceViewContributions('locked-tab-test', []);
  }
});

it('activeTabUrlOf returns the active tab descriptor URL', () => {
  const metadata = menus[0].children[0].children[0].record;
  const target = getMenuNavigationTarget(metadata);

  assert.ok(target);

  const tab: MenuTab = {
    key: 'menu:metadata',
    title: 'Metadata',
    target,
    pageDescriptor: {
      pageType: 'platform-route',
      openMode: 'workbench-route',
      hostType: 'platform-route-host',
      menuId: 'metadata',
      target: { route: '/platform/metadata' },
      tabPolicy: { identity: 'by-menu' },
    },
  };

  assert.equal(
    activeTabUrlOf({
      session: { currentUser },
      menus,
      tabs: [tab],
      activeTabKey: tab.key,
    }),
    '/platform/metadata',
  );
});

it('activeTabUrlOf keeps new-window external links on workbench-owned URLs', () => {
  const tab: MenuTab = {
    key: 'menu:external-bi',
    title: 'BI',
    pageDescriptor: {
      pageType: 'external-link',
      openMode: 'new-window',
      hostType: 'external-page-host',
      menuId: 'external-bi',
      target: { url: 'https://bi.example.com/report' },
      tabPolicy: { identity: 'by-menu' },
    },
  };

  assert.equal(
    activeTabUrlOf({
      session: { currentUser },
      menus,
      tabs: [tab],
      activeTabKey: tab.key,
    }),
    '/_platform/external?mode=new-window&url=https%3A%2F%2Fbi.example.com%2Freport',
  );
});

it('restoreWorkbenchStartupStateFromUrl activates the matching menu tab', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/platform/metadata');

  assert.equal(restored.activeTabKey, 'menu:metadata');
  assert.deepEqual(
    restored.tabs?.map((tab) => tab.title),
    ['Metadata'],
  );
  assert.equal(restored.tabs?.[0]?.target?.menuId, 'metadata');
});

it('restoreWorkbenchStartupStateFromUrl matches dynamic module menus with module context', () => {
  const state = {
    session: { currentUser },
    menus: [
      {
        record: {
          id: 'organization',
          schemeId: 'default',
          title: '机构管理',
          openMode: 'tab' as const,
          entryType: 'module' as const,
          moduleAlias: 'iam.organization',
        },
        children: [],
      },
    ],
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/iam/organization');

  assert.equal(restored.activeTabKey, 'menu:organization');
  assert.equal(restored.tabs?.[0]?.title, '机构管理');
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.pageType, 'dynamic-module');
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.target.moduleAlias, 'iam.organization');
  assert.equal(activeTabUrlOf(restored), '/iam/organization');
});

it('restoreWorkbenchStartupStateFromUrl preserves query when URL matches a menu tab', () => {
  const metadata = menus[0].children[0].children[0].record;
  const target = getMenuNavigationTarget(metadata);
  assert.ok(target);

  const defaultTab = openMenuTab([], metadata, target).tabs[0];
  const state = {
    session: { currentUser },
    menus,
    tabs: [defaultTab],
    activeTabKey: defaultTab.key,
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/platform/metadata?view=advanced');

  assert.equal(restored.activeTabKey, 'menu:metadata');
  assert.equal(restored.tabs?.length, 1);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.params?.view, 'advanced');
  assert.equal(activeTabUrlOf(restored), '/platform/metadata?view=advanced');
});

it('restoreWorkbenchStartupStateFromUrl prefers explicit menu id when routes are duplicated', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/platform/metadata?menu=metadata-shortcut');

  assert.equal(restored.activeTabKey, 'menu:metadata-shortcut');
  assert.equal(restored.tabs?.[0]?.title, 'Metadata Shortcut');
  assert.equal(restored.tabs?.[0]?.target?.menuId, 'metadata-shortcut');
});

it('restoreWorkbenchStartupStateFromUrl ignores explicit menu id when target does not match', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/platform/metadata?_muyunMenuId=runtime');

  assert.equal(restored.activeTabKey, 'menu:metadata');
  assert.equal(restored.tabs?.[0]?.title, 'Metadata');
  assert.equal(restored.tabs?.[0]?.target?.menuId, 'metadata');
});

const todoMenuRoutes = { businessMenuRoutes: { '/app/todo': 'demo.todo_item' } };
const todoMenuNodes: MenuTreeNode[] = [
  {
    record: {
      id: 'todo-board',
      schemeId: 'default',
      title: '待办事项',
      openMode: 'tab',
      entryType: 'route',
      routeOverride: true,
      route: '/app/todo',
      moduleAlias: 'demo.todo_item',
      entryParamsJson: '{"view":"todo-board"}',
    },
    children: [],
  },
  {
    record: {
      id: 'todo-management',
      schemeId: 'default',
      title: '待办管理',
      openMode: 'tab',
      entryType: 'module',
      moduleAlias: 'demo.todo_item',
    },
    children: [],
  },
];

it.each([undefined, 'demo.other_item'])(
  'requires an exact route registration to launch or restore a menu override (%s)',
  async (registeredModule) => {
    const options = {
      businessRoutePrefixes: ['/app'],
      businessMenuRoutes: registeredModule ? { '/app/todo': registeredModule } : undefined,
    };
    const board = todoMenuNodes[0]!.record;
    const target = getMenuNavigationTarget(board)!;
    const tab = createMenuTab(board, target, todoMenuRoutes);
    assert.throws(
      () => resolvePageDescriptor(target, options),
      /requires route \/app\/todo registered for demo.todo_item/,
    );
    assert.throws(() => createMenuTab(board, target, options), /requires route/);
    assert.equal(findFirstNavigationMenu(todoMenuNodes, options)?.id, 'todo-management');
    assert.deepEqual(restoreLockedWorkbenchTabs([tab], todoMenuNodes, options), []);
    assert.deepEqual(restoreSessionWorkbenchTabs([tab], todoMenuNodes, options), []);
    const state = await loadWorkbenchStartupState(
      {
        sessionClient: { current: async () => currentUser },
        menuClient: { mine: async () => ({ records: todoMenuNodes }) },
      },
      options,
    );
    assert.equal(state.activeTabKey, 'menu:todo-management');
  },
);

it('continues using business-route prefixes for a native route menu', () => {
  const native = { ...todoMenuNodes[0]!.record, routeOverride: false };
  const options = { businessRoutePrefixes: ['/app'] };
  const target = getMenuNavigationTarget(native)!;
  const tab = createMenuTab(native, target, options);
  assert.equal(tab.pageDescriptor?.pageType, 'business-route');
  assert.equal(tab.fullPath, '/app/todo');
});

it('keeps standard management and an application route for the same module separately addressable', () => {
  const [board, standard] = todoMenuNodes.map(({ record }) =>
    createMenuTab(record, getMenuNavigationTarget(record)!, todoMenuRoutes),
  );
  assert.equal(board?.key, 'menu:todo-board');
  assert.equal(board?.fullPath, '/app/todo?menu=todo-board');
  assert.equal(standard?.key, 'menu:todo-management');
  assert.equal(standard?.fullPath, '/demo/todo-item');
  const startup = { session: { currentUser }, menus: todoMenuNodes, tabs: [] };
  const first = restoreWorkbenchStartupStateFromUrl(startup, '/app/todo', todoMenuRoutes);
  assert.equal(first.activeTabKey, board?.key);
  assert.equal(first.tabs?.[0]?.pageDescriptor?.pageType, 'business-route');
  assert.equal(first.tabs?.[0]?.pageDescriptor?.target.moduleAlias, 'demo.todo_item');
  const second = restoreWorkbenchStartupStateFromUrl(first, standard!.fullPath!, todoMenuRoutes);
  assert.equal(second.activeTabKey, standard?.key);
  assert.equal(second.tabs?.[1]?.pageDescriptor?.pageType, 'dynamic-module');
  const restored = restoreWorkbenchStartupStateFromUrl(second, board!.fullPath!, todoMenuRoutes);
  assert.equal(restored.activeTabKey, board?.key);
  assert.equal(restored.tabs?.length, 2);
  assert.equal(restored.tabs?.[0]?.instanceKey, first.tabs?.[0]?.instanceKey);
  assert.equal(activeTabUrlOf(restored), board?.fullPath);
  assert.equal(pageDescriptorToUrl(restored.tabs![0]!.pageDescriptor!), '/app/todo?menu=todo-board');
  const locked = restoreLockedWorkbenchTabs([board!], todoMenuNodes, todoMenuRoutes);
  assert.equal(arrangeLockedMenuTabs(restored.tabs ?? [], locked)[0]?.fullPath, '/app/todo?menu=todo-board');
});

it('disambiguates a shared application path only with a matching visible menu identity', () => {
  const [board, standard] = todoMenuNodes;
  const archive = {
    record: { ...board!.record, id: 'archive', entryParamsJson: '{"view":"archive"}' },
    children: [],
  };
  const state = { session: { currentUser }, menus: [board!, standard!, archive], tabs: [] };
  assert.strictEqual(restoreWorkbenchStartupStateFromUrl(state, '/app/todo', todoMenuRoutes), state);
  const restored = restoreWorkbenchStartupStateFromUrl(
    state,
    '/app/todo?menu=archive&entryParamsJson=forged&_muyunEntryParams=forged&moduleAlias=iam.user&filter=recent',
    todoMenuRoutes,
  );
  assert.equal(restored.activeTabKey, 'menu:archive');
  const descriptor = restored.tabs?.[0]?.pageDescriptor;
  assert.equal(descriptor?.entryParamsJson, '{"view":"archive"}');
  assert.equal(descriptor?.target.moduleAlias, 'demo.todo_item');
  assert.equal(descriptor?.params?.filter, 'recent');
  assert.notProperty(descriptor?.params, 'moduleAlias');
  const refreshed = { ...state, menus: [board!, standard!] };
  assert.strictEqual(
    restoreWorkbenchStartupStateFromUrl(refreshed, '/app/todo?menu=archive', todoMenuRoutes),
    refreshed,
  );
  assert.deepEqual(restoreSessionWorkbenchTabs(restored.tabs ?? [], refreshed.menus, todoMenuRoutes), []);
  const revoked = { ...state, menus: [standard!] };
  assert.strictEqual(restoreWorkbenchStartupStateFromUrl(revoked, '/app/todo', todoMenuRoutes), revoked);
});

it.each(['demo.todo_item', 'demo.dashboard'])(
  'keeps a canonical module address when an application registration claims it (%s)',
  async (registeredModule) => {
    const [board, standard] = todoMenuNodes;
    const conflicting = {
      record: { ...board!.record, route: '/demo/todo-item', moduleAlias: registeredModule },
      children: [],
    };
    const menus = [
      { record: { id: 'group', title: 'Group', schemeId: 'default' }, children: [conflicting] },
      standard!,
    ];
    const state = { session: { currentUser }, menus, tabs: [] };
    const options = {
      businessMenuRoutes: { '/demo/todo-item': registeredModule },
      businessRoutePrefixes: ['/demo'],
    };
    const restored = restoreWorkbenchStartupStateFromUrl(state, '/demo/todo-item?menu=todo-board', options);
    assert.equal(restored.activeTabKey, 'menu:todo-management');
    assert.equal(restored.tabs?.[0]?.pageDescriptor?.pageType, 'dynamic-module');
    assert.equal(activeTabUrlOf(restored), '/demo/todo-item');

    assert.equal(findFirstNavigationMenu(menus, options)?.id, 'todo-management');
    const startup = await loadWorkbenchStartupState(
      {
        sessionClient: { current: async () => currentUser },
        menuClient: { mine: async () => ({ records: menus }) },
      },
      options,
    );
    assert.equal(startup.activeTabKey, 'menu:todo-management');
    assert.equal(activeTabUrlOf(startup), '/demo/todo-item');
    assert.equal(restoreWorkbenchStartupStateFromUrl(startup, '/', options), startup);
  },
);

it('activeTabUrlOf returns undefined when no active tab remains', () => {
  assert.equal(
    activeTabUrlOf({
      session: { currentUser },
      menus,
      tabs: [],
      activeTabKey: undefined,
    }),
    undefined,
  );
});

it('openDirectTab keeps authorization pages for different roles separate', () => {
  const first = openDirectTab([], {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    title: '授权 - 角色 A',
    target: { route: '/iam/role-authorization', query: { roleId: 'role-a' } },
    params: { roleId: 'role-a' },
    tabPolicy: { identity: 'by-params' },
  });
  const second = openDirectTab(first.tabs, {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    title: '授权 - 角色 B',
    target: { route: '/iam/role-authorization', query: { roleId: 'role-b' } },
    params: { roleId: 'role-b' },
    tabPolicy: { identity: 'by-params' },
  });

  assert.equal(second.tabs.length, 2);
  assert.notEqual(first.activeTabKey, second.activeTabKey);
  assert.match(
    second.activeTabKey,
    /^business-route:\/iam\/role-authorization:roleId=role-b:InstanceKey:[0-9a-f-]{36}$/i,
  );
});

it('openDirectTab reports reuse when the stable work view tab already exists', () => {
  const descriptor = {
    pageType: 'business-route' as const,
    openMode: 'workbench-route' as const,
    hostType: 'business-route-host' as const,
    title: '职员详情',
    target: {
      route: '/iam/employees',
      query: { workspaceView: 'iam.employee.detail', recordId: 'employee-1' },
    },
    params: { workspaceView: 'iam.employee.detail', recordId: 'employee-1' },
    tabPolicy: { identity: 'by-params' as const },
  };
  const first = openDirectTab([], descriptor);
  const reused = openDirectTab(first.tabs, descriptor);

  assert.equal(first.created, true);
  assert.equal(reused.created, false);
  assert.equal(reused.tabs.length, 1);
});

it('openDirectTab keeps the InstanceKey internal to the workbench tab', () => {
  const opened = openDirectTab([], {
    pageType: 'business-route',
    openMode: 'workbench-route',
    hostType: 'business-route-host',
    title: '角色授权',
    target: { route: '/iam/role-authorization', query: { roleId: 'role-a' } },
    params: { roleId: 'role-a' },
    tabPolicy: { identity: 'by-params' },
  });

  const tab = opened.tabs[0];
  assert.match(tab?.instanceKey ?? '', /^[0-9a-f-]{36}$/i);
  assert.equal(new URL(tab?.fullPath ?? '', 'http://muyun.local').searchParams.get('InstanceKey'), null);
});

it('restores one logical workspace tab from public URLs while retaining its instance and current inner tab', () => {
  const governanceView = {
    type: 'platform.module.governance',
    route: '/_platform/workspace/platform.module.governance',
    moduleAlias: 'platform.module',
    component: { template: '<div />' },
    presentations: ['tab'] as const,
    titleKey: 'platform.workspace-view.governance.title',
    titleArgsOf: ({ moduleAlias }: { moduleAlias: string }) => ({ module: moduleAlias }),
    titleOf: ({ moduleAlias }: { moduleAlias: string }) => `低代码治理：${moduleAlias}`,
    tabIdentityParamsOf: ({ moduleAlias }: { moduleAlias: string }) => ({ moduleAlias }),
    parse: (query: Record<string, unknown>) => {
      const moduleAlias = query.moduleAlias;
      const moduleTitle = query.moduleTitle;
      const governanceTab = query.governanceTab;
      return typeof moduleAlias === 'string' && moduleAlias
        ? {
            moduleAlias,
            ...(typeof moduleTitle === 'string' ? { moduleTitle } : {}),
            ...(typeof governanceTab === 'string' ? { governanceTab } : {}),
          }
        : undefined;
    },
  };
  configureWorkspaceViewContributions('workspace-public-url-restore-test', [governanceView]);
  try {
    const state = { session: { currentUser }, menus, tabs: [] };
    const metadataUrl =
      '/_platform/workspace/platform.module.governance?workspaceView=platform.module.governance&workspacePresentation=tab&moduleAlias=education.exam&moduleTitle=%E8%80%83%E8%AF%95%E7%AE%A1%E7%90%86&governanceTab=metadata';
    const metadata = restoreWorkbenchStartupStateFromUrl(state, metadataUrl);
    const first = metadata.tabs?.[0];

    assert.equal(metadata.tabs?.length, 1);
    assert.equal(first?.title, '低代码治理：education.exam');
    assert.equal(first?.pageDescriptor?.titleText?.languages.en?.text, 'Low-code governance: education.exam');
    assert.match(first?.instanceKey ?? '', /^[0-9a-f-]{36}$/i);
    assert.equal(first?.pageDescriptor?.params?.moduleAlias, 'education.exam');
    assert.notProperty(first?.pageDescriptor?.params ?? {}, 'governanceTab');
    assert.equal(businessRouteTargetOf(first).query?.governanceTab, 'metadata');
    assert.equal(new URL(first?.fullPath ?? '', 'http://muyun.local').searchParams.get('InstanceKey'), null);

    const actions = restoreWorkbenchStartupStateFromUrl(
      metadata,
      metadataUrl.replace('governanceTab=metadata', 'governanceTab=actions'),
    );
    const restored = actions.tabs?.[0];

    assert.equal(actions.tabs?.length, 1);
    assert.equal(actions.activeTabKey, metadata.activeTabKey);
    assert.equal(restored?.key, first?.key);
    assert.equal(restored?.instanceKey, first?.instanceKey);
    assert.equal(businessRouteTargetOf(restored).query?.governanceTab, 'actions');
    assert.equal(
      new URL(restored?.fullPath ?? '', 'http://muyun.local').searchParams.get('InstanceKey'),
      null,
    );
  } finally {
    configureWorkspaceViewContributions('workspace-public-url-restore-test', []);
  }
});

it('restores a role detail workspace view whose route is also a standard module URL', () => {
  const restored = restoreWorkbenchStartupStateFromUrl(
    { session: { currentUser }, menus, tabs: [] },
    '/iam/role?recordId=tenant_admin_2a97516c354b6884&scopeId=demo&scopeKind=tenant&workspacePresentation=drawer&workspaceView=iam.role.detail',
  );
  const descriptor = restored.tabs?.[0]?.pageDescriptor;
  if (descriptor?.pageType !== 'business-route') throw new Error('Expected a restored business route');

  assert.equal(descriptor.target.route, '/iam/role');
  assert.equal(descriptor.target.query?.workspaceView, 'iam.role.detail');
  assert.equal(descriptor.target.query?.workspacePresentation, 'drawer');
  assert.equal(requestsWorkspaceView(descriptor), true);
  assert.equal(resolveWorkspaceView(descriptor)?.presentation, 'drawer');
  const tab = {
    ...descriptor,
    target: { ...descriptor.target, query: { ...descriptor.target.query, workspacePresentation: 'tab' } },
  };
  assert.equal(requestsWorkspaceView(tab), true);
  assert.equal(resolveWorkspaceView(tab)?.presentation, 'tab');
  assert.equal(
    resolveWorkspaceView({ ...tab, target: { ...tab.target, route: '/iam/role/' } })?.presentation,
    'tab',
  );
  assert.equal(
    resolveWorkspaceView({ ...tab, target: { ...tab.target, route: '/iam/permissions' } }),
    undefined,
  );
  assert.equal(requestsWorkspaceView({ target: { ...descriptor.target, query: undefined } }), false);
});

it('restoreWorkbenchStartupStateFromUrl creates direct tab when URL has no menu match', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(
    state,
    '/crm/customer/list?status=active&_muyunMenuId=missing&_muyunEntryParams=forged',
  );

  assert.equal(restored.activeTabKey, 'platform-route:/crm/customer/list');
  assert.equal(restored.tabs?.[0]?.target, undefined);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.menuId, undefined);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.entryParamsJson, undefined);
  assert.equal(platformRouteTargetOf(restored.tabs?.[0]).route, '/crm/customer/list');
});

it('restores a readable module URL through the matching visible menu without an instance marker', () => {
  const restored = restoreWorkbenchStartupStateFromUrl(
    {
      session: { currentUser },
      menus: platformAdminMenus,
      tabs: [],
    },
    '/config/modules',
    { dynamicModuleRoutes: { '/config/modules': 'platform.module' } },
  );

  assert.equal(restored.activeTabKey, 'menu:platform.menu.module.platform.module');
  assert.equal(restored.tabs?.[0]?.title, '模块管理');
  assert.equal(restored.tabs?.[0]?.fullPath, '/config/modules');
});

it('retains the mounted menu instance across public URL restoration and reopening the same menu', () => {
  const options = { dynamicModuleRoutes: { '/config/modules': 'platform.module' } };
  const first = restoreWorkbenchStartupStateFromUrl(
    { session: { currentUser }, menus: platformAdminMenus, tabs: [] },
    '/config/modules',
    options,
  );
  const instance = first.tabs?.[0]?.instanceKey;
  assert.ok(instance);
  assert.equal(first.tabs?.[0]?.pageDescriptor?.params?.InstanceKey, instance);
  const restored = restoreWorkbenchStartupStateFromUrl(first, '/config/modules', options);
  assert.equal(restored.tabs?.length, 1);
  assert.equal(restored.tabs?.[0]?.instanceKey, instance);
  const menu = platformAdminMenus[0].children[0].children[1].record;
  assert.equal(menu.moduleAlias, 'platform.module');
  const target = getMenuNavigationTarget(menu);
  assert.ok(target);
  const reopened = openMenuTab(restored.tabs ?? [], menu, target, options);
  assert.equal(reopened.tabs.length, 1);
  assert.equal(reopened.tabs[0]?.instanceKey, instance);
  assert.equal(reopened.tabs[0]?.pageDescriptor?.params?.InstanceKey, instance);
  assert.equal(reopened.tabs[0]?.fullPath, '/config/modules');
});

it('repairs a retained shell instance missing from its legacy descriptor without replacing the mounted page', () => {
  const options = { dynamicModuleRoutes: { '/config/modules': 'platform.module' } };
  const original = restoreWorkbenchStartupStateFromUrl(
    { session: { currentUser }, menus: platformAdminMenus, tabs: [] },
    '/config/modules',
    options,
  );
  const tab = original.tabs?.[0];
  assert.ok(tab?.pageDescriptor);
  const legacyTab = { ...tab, pageDescriptor: { ...tab.pageDescriptor, params: {} } };
  const restored = restoreWorkbenchStartupStateFromUrl(
    { ...original, tabs: [legacyTab] },
    '/config/modules',
    options,
  );
  assert.equal(restored.tabs?.[0]?.instanceKey, tab.instanceKey);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.params?.InstanceKey, tab.instanceKey);
});

it('restoreWorkbenchStartupStateFromUrl restores a module OpenAPI document as a direct tab', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
    activeTabKey: undefined,
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/openapi/education.teacher');

  assert.equal(restored.tabs?.length, 1);
  assert.equal(restored.tabs?.[0]?.title, 'education.teacher.OpenAPI');
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.target.moduleAlias, 'education.teacher');
  assert.equal(activeTabUrlOf(restored), '/openapi/education.teacher');
});

it('restoreWorkbenchStartupStateFromUrl falls back to the menu route when no workspace view is declared', () => {
  const state = {
    session: { currentUser },
    menus: [
      {
        record: {
          id: 'iam.employee.menu',
          schemeId: 'default',
          title: '职员管理',
          openMode: 'tab' as const,
          route: '/iam/employees',
          moduleAlias: 'iam.employee',
        },
        children: [],
      },
    ],
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(
    state,
    '/iam/employees?recordId=employee-1&workspacePresentation=tab&workspaceView=iam.employee.detail&_muyunTitle=Alice',
    { businessRoutePrefixes: ['/iam/employees'] },
  );

  assert.equal(restored.activeTabKey, 'business-route:/iam/employees');
  assert.equal(restored.tabs?.[0]?.title, '/iam/employees');
  assert.equal(restored.tabs?.[0]?.target, undefined);
  assert.equal(businessRouteTargetOf(restored.tabs?.[0]).query?.workspaceView, 'iam.employee.detail');
});

it('restoreWorkbenchStartupStateFromUrl does not restore window menus as workbench menu tabs', () => {
  const state = {
    session: { currentUser },
    menus: [
      {
        record: {
          id: 'external-bi',
          schemeId: 'default',
          title: 'External BI',
          openMode: 'window' as const,
          moduleAlias: 'ops.report',
          externalUrl: 'https://bi.example.com/report',
        },
        children: [],
      },
    ],
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(
    state,
    '/_platform/external?_muyunMenuId=external-bi&_muyunTitle=External%20BI&mode=new-window&url=https%3A%2F%2Fbi.example.com%2Freport',
  );

  assert.equal(restored.activeTabKey, 'external-link:https://bi.example.com/report');
  assert.equal(restored.tabs?.[0]?.target, undefined);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.menuId, undefined);
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.openMode, 'new-window');
});

it('restoreWorkbenchStartupStateFromUrl keeps current state for invalid workbench-owned URLs', () => {
  const metadata = menus[0].children[0].children[0].record;
  const target = getMenuNavigationTarget(metadata);
  assert.ok(target);

  const defaultTab = openMenuTab([], metadata, target).tabs[0];
  const state = {
    session: { currentUser },
    menus,
    tabs: [defaultTab],
    activeTabKey: defaultTab.key,
  };

  for (const url of ['/_platform/external', '/_platform/workspace']) {
    const restored = restoreWorkbenchStartupStateFromUrl(state, url);

    assert.equal(restored.activeTabKey, 'menu:metadata');
    assert.equal(restored.tabs?.length, 1);
    assert.equal(restored.tabs?.[0]?.key, 'menu:metadata');
  }
});

it('restoreWorkbenchStartupStateFromUrl keeps empty workspace for invalid workbench-owned URLs', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
    activeTabKey: undefined,
  };

  for (const url of ['/platform/dynamic', '/platform/dynamic//list']) {
    const restored = restoreWorkbenchStartupStateFromUrl(state, url);

    assert.equal(restored.activeTabKey, undefined);
    assert.deepEqual(restored.tabs, []);
  }
});

it('restoreWorkbenchStartupStateFromUrl matches dynamic menu without title query', () => {
  const state = {
    session: { currentUser },
    menus,
    tabs: [],
  };

  const restored = restoreWorkbenchStartupStateFromUrl(state, '/platform/runtime');

  assert.equal(restored.activeTabKey, 'menu:runtime');
  assert.equal(restored.tabs?.[0]?.title, 'Runtime');
  assert.equal(restored.tabs?.[0]?.target?.menuId, 'runtime');
});

it('restoreWorkbenchStartupStateFromUrl retains the visible menu title for a canonical dynamic URL', () => {
  const restored = restoreWorkbenchStartupStateFromUrl(
    {
      session: { currentUser },
      menus,
      tabs: [],
    },
    '/platform/runtime',
  );

  assert.equal(restored.tabs?.[0]?.title, 'Runtime');
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.title, 'Runtime');
});

it('restoreWorkbenchStartupStateFromUrl does not trust a shared dynamic URL title over the visible menu title', () => {
  const restored = restoreWorkbenchStartupStateFromUrl(
    {
      session: { currentUser },
      menus: platformAdminMenus,
      tabs: [],
    },
    '/iam/tenant?_muyunTitle=Forged',
  );

  assert.equal(restored.tabs?.[0]?.title, '租户管理');
  assert.equal(restored.tabs?.[0]?.pageDescriptor?.title, '租户管理');
});

it('restores workspace and API titles from the owning application language resources', async () => {
  const { createLanguageContext, presentationLabel } = await import('@muyun/web-core');
  const language = createLanguageContext({ languageTag: 'en' });
  language.setCatalog({
    ...language.catalog.value,
    languages: [
      ...language.catalog.value.languages,
      { tag: 'de', nativeName: 'Deutsch', direction: 'ltr', fallbackTag: 'en' },
    ],
  });
  language.registerResources('de', {
    'consumer.device.title': 'Gerät {recordId}',
    'platform.screen.OpenApiCatalogView.module-api-directory': 'Modul-API-Verzeichnis',
  });
  language.setLanguage('de');
  const view = {
    type: 'consumer.device.detail',
    route: '/_workspace/consumer.device',
    moduleAlias: 'consumer.device',
    component: { template: '<div />' },
    presentations: ['tab'] as const,
    titleKey: 'consumer.device.title',
    titleArgsOf: (input: { recordId: string }) => input,
    titleOf: ({ recordId }: { recordId: string }) => `设备 ${recordId}`,
    parse: (query: Record<string, unknown>) =>
      typeof query.recordId === 'string' ? { recordId: query.recordId } : undefined,
  };
  configureWorkspaceViewContributions('owner-language-restore', [view]);
  try {
    const state = { session: { currentUser }, menus, tabs: [] };
    const url =
      '/_workspace/consumer.device?workspaceView=consumer.device.detail&workspacePresentation=tab&recordId=1';
    const restored = restoreWorkbenchStartupStateFromUrl(state, url, {}, false, language);
    const tab = restored.tabs![0]!;
    const revision = language.revision.value;
    for (const item of [
      tab,
      ...restoreLockedWorkbenchTabs([tab], menus, {}, language),
      ...restoreSessionWorkbenchTabs([tab], menus, {}, language),
    ]) {
      assert.equal(item.title, '设备 1');
      assert.equal(presentationLabel(item.title, item.pageDescriptor?.titleText, language), 'Gerät 1');
    }
    const api = restoreWorkbenchStartupStateFromUrl(state, '/openapi', {}, false, language).tabs![0]!;
    assert.equal(
      presentationLabel(api.title, api.pageDescriptor?.titleText, language),
      'Modul-API-Verzeichnis',
    );
    assert.equal(language.languageTag.value, 'de');
    assert.equal(language.revision.value, revision);
  } finally {
    configureWorkspaceViewContributions('owner-language-restore', []);
  }
});

it.each(['', '?MenuId=category'])(
  'retains the current menu text source when restoring a default page title from a public URL %s',
  async (query) => {
    const { createLanguageContext, createCodeTextPresentation, presentationLabel } =
      await import('@muyun/web-core');
    const language = createLanguageContext({
      languageTag: 'en',
      resources: { en: { 'test.category-name': 'Equipment categories' } },
    });
    const titleText = createCodeTextPresentation('test.category-name', '设备分类', language);
    const menu = {
      id: 'category',
      schemeId: 'default',
      title: '设备分类',
      titleText,
      entryType: 'module' as const,
      openMode: 'tab' as const,
      moduleAlias: 'quality.category',
    };
    const restored = restoreWorkbenchStartupStateFromUrl(
      { session: { currentUser }, menus: [{ record: menu, children: [] }], tabs: [] },
      '/quality/categories' + query,
      { dynamicModuleRoutes: { '/quality/categories': 'quality.category' } },
      false,
      language,
    );
    const descriptor = restored.tabs?.[0]?.pageDescriptor;
    assert.ok(descriptor);
    assert.equal(
      presentationLabel(descriptor.title!, descriptor.titleText, language),
      'Equipment categories',
    );
    assert.equal(descriptor.titleText?.source.sourceId, titleText.source.sourceId);
    const customized: MenuTab = {
      ...restored.tabs![0]!,
      title: 'My equipment',
      pageDescriptor: { ...descriptor, title: 'My equipment', titleText: undefined },
    };
    const reopened = openMenuTab([customized], menu, getMenuNavigationTarget(menu)!, {
      dynamicModuleRoutes: { '/quality/categories': 'quality.category' },
    });
    assert.equal(reopened.tabs[0]?.pageDescriptor?.title, 'My equipment');
    assert.equal(reopened.tabs[0]?.pageDescriptor?.titleText, undefined);
  },
);

it('borrows only a unique visible list title for a direct record without inheriting list context', async () => {
  const { createLanguageContext, createCodeTextPresentation } = await import('@muyun/web-core');
  const titleText = createCodeTextPresentation(
    'test.users',
    '用户管理',
    createLanguageContext({ languageTag: 'zh-CN' }),
  );
  const record: MenuRecord = {
    id: 'directory',
    schemeId: 'app',
    title: '用户管理',
    entryType: 'module',
    openMode: 'tab',
    moduleAlias: 'iam.user',
    pageMode: 'LIST',
    entryParamsJson: '{"tenantId":"other"}',
    defaultUiConfigId: 'list-ui',
    defaultQueryTemplateId: 'list-template',
    titleText,
  };
  const state = { session: { currentUser }, menus: [{ record, children: [] }] };
  const url = '/iam/user?mode=detail&recordId=alice';
  const restored = restoreWorkbenchStartupStateFromUrl(state, url);
  const tab = restored.tabs![0]!;
  assert.equal(tab.title, '用户管理');
  assert.deepEqual(tab.pageDescriptor?.titleText, titleText);
  assert.equal(tab.pageDescriptor?.menuId, undefined);
  assert.equal(tab.pageDescriptor?.entryParamsJson, undefined);
  assert.equal(tab.pageDescriptor?.tabPolicy.identity, 'by-params');
  assert.deepEqual(tab.pageDescriptor?.target, { moduleAlias: 'iam.user', pageMode: 'DETAIL' });
  assert.equal(activeTabUrlOf(restored), url);
  assert.equal(
    restoreWorkbenchStartupStateFromUrl(state, url, { title: 'Alice' }, true).tabs![0]?.title,
    'Alice',
  );
  const other = {
    record: { ...record, title: '分区账号', titleText: undefined, id: 'other', openMode: 'window' as const },
    children: [],
  };
  assert.equal(
    restoreWorkbenchStartupStateFromUrl({ ...state, menus: [other] }, url).tabs![0]?.title,
    '分区账号',
  );
  assert.equal(
    restoreWorkbenchStartupStateFromUrl({ ...state, menus: [...state.menus, other] }, url).tabs![0]?.title,
    'iam.user',
  );
  other.record.enabled = false;
  assert.equal(
    restoreWorkbenchStartupStateFromUrl({ ...state, menus: [other, ...state.menus] }, url).tabs![0]?.title,
    '用户管理',
  );
});

it.each([
  '/iam/role?roleId=sales&workspaceView=iam.role.members&workspacePresentation=tab',
  '/iam/role?roleId=sales&workspaceView=iam.role.members',
  '/iam/role/?roleId=sales&workspaceView=iam.role.members&workspacePresentation=tab',
])('isolates an incomplete member link from the role editor at %s', (url) => {
  const state = { session: { currentUser }, menus: [], tabs: [] };
  const options = {
    businessRoutePrefixes: ['/iam/role'],
    businessModuleRoutes: { 'iam.role': '/iam/role' },
    businessRouteLayouts: { '/iam/role': 'workspace' as const },
  };
  const normal = restoreWorkbenchStartupStateFromUrl(state, '/iam/role', options);
  const editor = normal.tabs?.[0]?.pageDescriptor;
  if (editor?.pageType !== 'business-route') throw new Error('Expected the role editor route');
  assert.equal(requestsWorkspaceView(editor), false);

  const invalid = restoreWorkbenchStartupStateFromUrl(normal, url, options);
  assert.equal(invalid.tabs?.length, 2);
  assert.notEqual(invalid.activeTabKey, normal.activeTabKey);
  assert.equal(businessRouteTargetOf(invalid.tabs?.[1]).query?.workspaceView, 'iam.role.members');
  const requested = invalid.tabs?.[1]?.pageDescriptor;
  if (requested?.pageType !== 'business-route') throw new Error('Expected an invalid workspace route');
  assert.equal(requestsWorkspaceView(requested), true);
  assert.equal(resolveWorkspaceView(requested), undefined);
});

it('shares one verification tab per tenant and account and restores the latest requested action', () => {
  const options = {
    businessRoutePrefixes: ['/iam/permissions'],
    businessModuleRoutes: { 'iam.permission_query': '/iam/permissions' },
  };
  const url = (tenant: string, user: string, action: string) =>
    `/iam/permissions?workspaceView=iam.permissions.account&workspacePresentation=tab&userId=${user}&tenantId=${tenant}&moduleAlias=sales.m0&actionCode=${action}`;
  const first = restoreWorkbenchStartupStateFromUrl(
    { session: { currentUser }, menus: [], tabs: [] },
    url('a', 'u', 'export'),
    options,
  );
  const second = restoreWorkbenchStartupStateFromUrl(first, url('a', 'u', 'view'), options);
  assert.equal(second.tabs?.length, 1);
  assert.equal(first.activeTabKey, second.activeTabKey);
  const page = second.tabs?.[0]?.pageDescriptor;
  if (page?.pageType !== 'business-route') throw new Error('Expected permission workspace');
  assert.deepEqual(resolveWorkspaceView(page)?.input, {
    userId: 'u',
    tenantId: 'a',
    moduleAlias: 'sales.m0',
    actionCode: 'view',
  });
  const next = restoreWorkbenchStartupStateFromUrl(second, url('a', 'v', 'view'), options);
  const anotherTenant = restoreWorkbenchStartupStateFromUrl(next, url('b', 'u', 'view'), options);
  assert.equal(anotherTenant.tabs?.length, 3);
  const restored = restoreSessionWorkbenchTabs(anotherTenant.tabs!, [], options);
  const account = restored[1]!;
  assert.equal(account.instanceKey, undefined);
  const renamed = renameWorkbenchTab(restored, account.key, 'lisi · 查看');
  assert.equal(renamed[1]!.title, 'lisi · 查看');
  assert.equal(renamed[1]!.pageDescriptor?.target, account.pageDescriptor?.target);
  assert.equal(renamed[0], restored[0]);
  assert.equal(renamed[2], restored[2]);
});
