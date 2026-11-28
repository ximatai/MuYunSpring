import { platformLanguageContext, createCodeTextPresentation } from '@muyun/web-core';
import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import type { AppWorkbenchNavigation } from '@/consumer/workbenchNavigation';
import Workbench from '@/platform-workbench/Workbench.vue';
import RecordDetailDrawer from '@/platform-components/RecordDetailDrawer.vue';
import { useWorkbenchNavigation, type WorkbenchNavigation } from '@/platform-workbench/workbenchNavigation';
import type { MenuTreeNode, WorkbenchStartupState } from '@/web-contracts';
import {
  getMenuNavigationTarget,
  type PageDescriptorResolveOptions,
} from '@/platform-workbench/menuNavigation';
import { configureUserPreferenceBackend } from '@/web-core/userPreferences';
import {
  clearWorkspaceViewUnsavedState,
  registerWorkspaceViewUnsavedState,
  workspaceViewUnsavedStateSources,
} from '@/platform-workbench/workspaceViewUnsavedState';

const discardFeedback = vi.hoisted(() => ({ confirm: vi.fn<() => Promise<boolean>>(), busy: vi.fn() }));
vi.mock('@muyun/vue-ui-antdv', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/vue-ui-antdv')>()),
  confirmAction: discardFeedback.confirm,
  showErrorMessage: discardFeedback.busy,
}));

beforeEach(() => {
  discardFeedback.confirm.mockReset().mockResolvedValue(false);
  discardFeedback.busy.mockReset();
});
afterEach(() => {
  clearWorkspaceViewUnsavedState('menu:A');
  clearWorkspaceViewUnsavedState('menu:B');
});

const tabs = [
  {
    instanceKey: 'menu:A',
    key: 'menu:A',
    title: 'A',
    fullPath: '/a?InstanceKey=menu%3AA',
    target: { menuId: 'A', menuType: 'route' as const, openMode: 'tab' as const, route: '/a' },
    pageDescriptor: {
      pageType: 'business-route' as const,
      openMode: 'workbench-route' as const,
      hostType: 'business-route-host' as const,
      target: { route: '/a' },
      tabPolicy: { identity: 'by-menu' as const },
    },
    closable: true,
  },
  {
    instanceKey: 'menu:B',
    key: 'menu:B',
    title: 'B',
    fullPath: '/b?InstanceKey=menu%3AB',
    target: { menuId: 'B', menuType: 'route' as const, openMode: 'tab' as const, route: '/b' },
    pageDescriptor: {
      pageType: 'business-route' as const,
      openMode: 'workbench-route' as const,
      hostType: 'business-route-host' as const,
      target: { route: '/b' },
      tabPolicy: { identity: 'by-menu' as const },
    },
    closable: true,
  },
];

function startup(): WorkbenchStartupState {
  return {
    session: { currentUser: { userId: 'u1', username: 'tester', tenantId: 'tenant', system: false } },
    menus: tabs.map((tab) => ({
      record: {
        id: tab.target.menuId,
        title: tab.title,
        schemeId: 'test',
        moduleAlias: 'test.workspace',
        entryType: 'route',
        openMode: 'tab',
        route: tab.target.route,
      },
      children: [],
    })),
    tabs: structuredClone(tabs),
    activeTabKey: 'menu:A',
  };
}

function mountShell() {
  return mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      location: tabs[0]!.fullPath,
      realtimeStatus: 'connected',
      themeAppearance: 'dark',
    },
  });
}

function mountShellWithNavigation(loadMenus?: () => Promise<MenuTreeNode[]>) {
  let navigation: WorkbenchNavigation | undefined;
  // eslint-disable-next-line vue/one-component-per-file -- The probe only exposes the shell's provided navigation to this test.
  const NavigationProbe = defineComponent({
    setup() {
      navigation = useWorkbenchNavigation();
      return () => h('div');
    },
  });
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      loadMenus,
      location: tabs[0]!.fullPath,
      realtimeStatus: 'connected',
      themeAppearance: 'dark',
    },
    slots: {
      default: () => h(NavigationProbe),
    },
  });
  return { wrapper, navigation: () => navigation };
}

async function syncStartup(wrapper: ReturnType<typeof mountShell>) {
  const state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState | undefined;
  if (state) await wrapper.setProps({ startup: state });
}

it('keeps pinned tab order in account preferences after a drag reorder', async () => {
  const save = vi.fn().mockResolvedValue(undefined);
  configureUserPreferenceBackend({ load: vi.fn().mockResolvedValue(undefined), save, remove: vi.fn() });
  const wrapper = mountShell();
  const workbench = wrapper.findComponent(Workbench);

  await workbench.vm.$emit('toggleTabLock', 'menu:A');
  await syncStartup(wrapper);
  await workbench.vm.$emit('toggleTabLock', 'menu:B');
  await syncStartup(wrapper);
  await workbench.vm.$emit('reorderTabs', ['menu:B', 'menu:A']);
  await flushPromises();

  const state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState | undefined;
  expect(state?.tabs?.map((tab) => tab.key)).toEqual(['menu:B', 'menu:A']);
  expect(save).toHaveBeenLastCalledWith('workbench.locked-tabs', expect.stringContaining('"key":"menu:B"'));
  wrapper.unmount();
  configureUserPreferenceBackend(undefined);
});

it('does not let a slow pinned-tab restore overwrite a local lock change', async () => {
  let resolveLoad!: (value: unknown) => void;
  const load = new Promise<unknown>((resolve) => {
    resolveLoad = resolve;
  });
  configureUserPreferenceBackend({ load: vi.fn().mockReturnValue(load), save: vi.fn(), remove: vi.fn() });
  const wrapper = mountShell();
  const workbench = wrapper.findComponent(Workbench);

  await workbench.vm.$emit('toggleTabLock', 'menu:B');
  await syncStartup(wrapper);
  resolveLoad([]);
  await flushPromises();

  expect(workbench.props('lockedTabKeys')).toEqual(['menu:B']);
  wrapper.unmount();
  configureUserPreferenceBackend(undefined);
});

it('passes standard appearance and connection state through to the workbench', () => {
  const wrapper = mountShell();
  const workbench = wrapper.findComponent(Workbench);

  expect(workbench.props('themeAppearance')).toBe('dark');
  expect(workbench.props('realtimeStatus')).toBe('connected');
});

it('forwards a failed-load retry to the consumer that owns startup', async () => {
  const wrapper = mount(AppWorkbenchShell, {
    props: { startup: startup(), location: '/a', error: '服务暂时未就绪' },
  });
  await wrapper
    .findAll('button')
    .find((button) => button.text() === '重试加载')!
    .trigger('click');
  expect(wrapper.emitted('retryLoad')).toHaveLength(1);
  expect(wrapper.emitted('navigate')).toBeUndefined();
  wrapper.unmount();
});

async function mountRoutedShell(
  initialState: WorkbenchStartupState,
  path: string,
  resolveOptions: PageDescriptorResolveOptions = {},
) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/:pathMatch(.*)*', component: { template: '<div />' } }],
  });
  await router.push(path);
  await router.isReady();
  const startupState = ref(initialState);
  const ShellHarness = defineComponent({
    setup() {
      return () =>
        h(
          AppWorkbenchShell,
          {
            startup: startupState.value,
            location: router.currentRoute.value.fullPath,
            resolveOptions,
            realtimeStatus: 'connected',
            themeAppearance: 'dark',
            'onUpdate:startup': (value: WorkbenchStartupState) => (startupState.value = value),
            onNavigate: ({ url, mode }: AppWorkbenchNavigation) => router[mode](url),
          },
          { default: () => [] },
        );
    },
  });
  const wrapper = mount(ShellHarness, { global: { plugins: [router] } });
  await flushPromises();
  return { wrapper, router, startupState };
}

it('uses the consumer router to apply an active tab change', async () => {
  const { wrapper, router } = await mountRoutedShell(startup(), '/a');
  const workbench = wrapper.findComponent(Workbench);

  await workbench.vm.$emit('changeTab', 'menu:B');
  await flushPromises();

  expect(router.currentRoute.value.fullPath).toBe('/b?InstanceKey=menu%3AB');
  wrapper.unmount();
});

it('creates independent tabs when the same user page opens twice', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  const workbenchNavigation = navigation();
  expect(workbenchNavigation).toBeDefined();

  expect(workbenchNavigation?.openRoute('/iam/users/form/user-1?action=view', { newInstance: true })).toEqual(
    {
      created: true,
    },
  );
  await syncStartup(wrapper);
  expect(workbenchNavigation?.openRoute('/iam/users/form/user-1?action=view', { newInstance: true })).toEqual(
    {
      created: true,
    },
  );

  const state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState;
  expect(state.tabs?.filter((tab) => tab.fullPath?.startsWith('/iam/users/form/user-1'))).toHaveLength(2);
  wrapper.unmount();
});

it('replaces the current tab address and closes it into the fallback address', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  const workbenchNavigation = navigation();
  expect(workbenchNavigation).toBeDefined();

  workbenchNavigation?.openRoute('/iam/users/form?action=add', { newInstance: true });
  await syncStartup(wrapper);
  expect(
    workbenchNavigation?.replaceRoute('/iam/users/form/user-1?action=view', {
      tabTitle: '浏览用户：alice',
    }),
  ).toEqual({ created: false });
  await syncStartup(wrapper);

  let state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState;
  const activeTabUrl = new URL(
    state.tabs?.find((tab) => tab.key === state.activeTabKey)?.fullPath ?? '',
    'http://muyun.local',
  );
  expect(activeTabUrl.pathname).toBe('/iam/users/form/user-1');
  expect(activeTabUrl.searchParams.get('action')).toBe('view');
  expect(activeTabUrl.searchParams.get('InstanceKey')).toBeNull();
  expect(state.tabs?.find((tab) => tab.key === state.activeTabKey)?.instanceKey).toMatch(/^[0-9a-f-]{36}$/i);
  expect(state.tabs?.find((tab) => tab.key === state.activeTabKey)?.title).toBe('浏览用户：alice');
  expect(wrapper.emitted('navigate')?.at(-1)?.[0]).toMatchObject({ mode: 'replace' });

  expect(workbenchNavigation?.closeCurrentTab('/a')).toEqual({ created: false });
  await flushPromises();
  await syncStartup(wrapper);
  state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState;
  expect(state.tabs?.some((tab) => tab.fullPath?.includes('/iam/users/form/user-1'))).toBe(false);
  expect(state.activeTabKey).toBe('menu:A');
  expect(wrapper.emitted('navigate')?.at(-1)?.[0]).toMatchObject({ mode: 'replace' });
  wrapper.unmount();
});

it('closes a clean current tab immediately and reports creation of a missing fallback', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  expect(navigation()?.closeCurrentTab('/new-fallback')).toEqual({ created: true });
  const state = wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState;
  expect(state.tabs?.some((tab) => tab.key === 'menu:A')).toBe(false);
  expect(state.tabs?.find((tab) => tab.key === state.activeTabKey)?.fullPath).toBe('/new-fallback');
  expect(discardFeedback.confirm).not.toHaveBeenCalled();
  wrapper.unmount();
});

it('protects public close-page navigation while a workspace mutation is in flight', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  registerWorkspaceViewUnsavedState(
    'menu:A',
    '业务保存',
    () => false,
    () => true,
  );
  navigation()?.closePage('menu:A');
  await flushPromises();
  expect(discardFeedback.busy).toHaveBeenCalledWith(expect.stringContaining('业务保存'));
  expect(discardFeedback.confirm).not.toHaveBeenCalled();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toHaveLength(2);
  wrapper.unmount();
});

it('keeps or closes a dirty tab according to the shared discard decision', async () => {
  const wrapper = mountShell();
  await flushPromises();
  await syncStartup(wrapper);
  registerWorkspaceViewUnsavedState('menu:A', '流程配置', () => true);
  const workbench = wrapper.findComponent(Workbench);
  workbench.vm.$emit('closeTab', 'menu:A');
  await flushPromises();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toHaveLength(2);
  expect(workspaceViewUnsavedStateSources('menu:A')).toEqual(['流程配置']);
  discardFeedback.confirm.mockResolvedValue(true);
  workbench.vm.$emit('closeTab', 'menu:A');
  await flushPromises();
  expect(
    (wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs?.map((tab) => tab.key),
  ).toEqual(['menu:B']);
  expect(workspaceViewUnsavedStateSources('menu:A')).toEqual([]);
  wrapper.unmount();
});

it('protects a batch close as one operation and rechecks mutations after confirmation', async () => {
  const wrapper = mountShell();
  await flushPromises();
  await syncStartup(wrapper);
  let busy = true;
  registerWorkspaceViewUnsavedState('menu:A', '配置', () => true);
  registerWorkspaceViewUnsavedState(
    'menu:B',
    '办理',
    () => false,
    () => busy,
  );
  const workbench = wrapper.findComponent(Workbench);
  workbench.vm.$emit('closeTabs', ['menu:A', 'menu:B']);
  await flushPromises();
  expect(discardFeedback.confirm).not.toHaveBeenCalled();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toHaveLength(2);
  busy = false;
  let resolveConfirmation!: (confirmed: boolean) => void;
  discardFeedback.confirm.mockReturnValue(
    new Promise((resolve) => {
      resolveConfirmation = resolve;
    }),
  );
  workbench.vm.$emit('closeTabs', ['menu:A', 'menu:B']);
  await flushPromises();
  busy = true;
  resolveConfirmation(true);
  await flushPromises();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toHaveLength(2);
  busy = false;
  discardFeedback.confirm.mockResolvedValue(true);
  workbench.vm.$emit('closeTabs', ['menu:A', 'menu:B']);
  await flushPromises();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toEqual([]);
  wrapper.unmount();
});

it('guards close-current-tab without changing its synchronous navigation result', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  registerWorkspaceViewUnsavedState('menu:A', '业务详情', () => true);
  const previousNavigations = wrapper.emitted('navigate')?.length ?? 0;
  expect(navigation()?.closeCurrentTab('/b')).toEqual({ created: false });
  await flushPromises();
  expect(wrapper.emitted('navigate')?.length ?? 0).toBe(previousNavigations);
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs).toHaveLength(2);
  discardFeedback.confirm.mockResolvedValue(true);
  expect(navigation()?.closeCurrentTab('/b')).toEqual({ created: false });
  await flushPromises();
  expect((wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).activeTabKey).toBe(
    'menu:B',
  );
  expect(workspaceViewUnsavedStateSources('menu:A')).toEqual([]);
  wrapper.unmount();
});

it('emits a page refresh only after its workspace state permits reconstruction', async () => {
  const wrapper = mountShell();
  await flushPromises();
  await syncStartup(wrapper);
  let busy = true;
  registerWorkspaceViewUnsavedState(
    'menu:A',
    '记录编辑',
    () => true,
    () => busy,
  );
  const refresh = wrapper.get('.workbench-page-refresh');
  await refresh.trigger('click');
  await flushPromises();
  expect(wrapper.emitted('refreshPage')).toBeUndefined();
  busy = false;
  await refresh.trigger('click');
  await flushPromises();
  expect(discardFeedback.confirm).toHaveBeenCalledWith(
    expect.objectContaining({ title: '刷新页面', okText: '刷新' }),
    platformLanguageContext,
  );
  expect(wrapper.emitted('refreshPage')).toBeUndefined();
  discardFeedback.confirm.mockResolvedValue(true);
  await refresh.trigger('click');
  await flushPromises();
  expect(wrapper.emitted('refreshPage')).toEqual([['menu:A']]);
  wrapper.unmount();
});

it('preserves descriptor URL semantics when a menu opens in a new window', async () => {
  const open = vi.spyOn(window, 'open').mockReturnValue(null);
  const wrapper = mountShell();
  const workbench = wrapper.findComponent(Workbench);
  const menu = {
    id: 'external-bi',
    schemeId: 'default',
    title: 'External BI',
    entryType: 'link' as const,
    moduleAlias: 'ops.report',
    openMode: 'window' as const,
    externalUrl: 'https://bi.example.com/report',
  };
  const target = {
    menuId: menu.id,
    menuType: 'link' as const,
    openMode: 'window' as const,
    moduleAlias: menu.moduleAlias,
    externalUrl: menu.externalUrl,
  };

  await workbench.vm.$emit('selectMenu', menu, target);

  expect(open).toHaveBeenCalledWith('https://bi.example.com/report', '_blank', 'noopener,noreferrer');
  open.mockRestore();
});

function todoStartup() {
  const standard = {
    id: 'todo-standard',
    schemeId: 'test',
    title: '待办管理',
    entryType: 'module' as const,
    moduleAlias: 'demo.todo_item',
    openMode: 'tab' as const,
  };
  const board = {
    ...standard,
    id: 'todo-board',
    title: '待办看板',
    entryType: 'route' as const,
    routeOverride: true,
    route: '/app/todo',
    entryParamsJson: '{"view":"board"}',
  };
  const start: WorkbenchStartupState = {
    ...startup(),
    menus: [board, standard].map((record) => ({ record, children: [] })),
    tabs: [],
    activeTabKey: undefined,
  };
  return { start, board };
}

it('switches and restores the standard and registered application entries for a shared module', async () => {
  const { start, board } = todoStartup();
  const options = { businessMenuRoutes: { '/app/todo': 'demo.todo_item' } };
  const { wrapper, startupState, router } = await mountRoutedShell(start, '/demo/todo-item', options);
  expect(startupState.value.activeTabKey).toBe('menu:todo-standard');
  await wrapper.findComponent(Workbench).vm.$emit('selectMenu', board, getMenuNavigationTarget(board)!);
  await flushPromises();
  expect(startupState.value.tabs?.map((tab) => tab.key)).toEqual(['menu:todo-standard', 'menu:todo-board']);
  const address = router.currentRoute.value.fullPath;
  expect(address).toBe('/app/todo?menu=todo-board');
  wrapper.unmount();

  const refreshed = await mountRoutedShell(start, address, options);
  expect(refreshed.startupState.value.activeTabKey).toBe('menu:todo-board');
  expect(refreshed.startupState.value.tabs?.[0]?.pageDescriptor).toMatchObject({
    pageType: 'business-route',
    target: { route: '/app/todo', moduleAlias: 'demo.todo_item' },
    entryParamsJson: '{"view":"board"}',
  });
  refreshed.wrapper.unmount();
});

it.each([undefined, 'demo.other_item'])(
  'blocks menu clicks without the exact application route registration (%s)',
  async (registeredModule) => {
    const { start, board } = todoStartup();
    const { wrapper, startupState, router } = await mountRoutedShell(start, '/demo/todo-item', {
      businessRoutePrefixes: ['/app'],
      businessMenuRoutes: registeredModule ? { '/app/todo': registeredModule } : undefined,
    });
    const workbench = wrapper.findComponent(Workbench);
    await workbench.vm.$emit('selectMenu', board, getMenuNavigationTarget(board)!);
    await flushPromises();
    expect(startupState.value.tabs?.map((tab) => tab.key)).toEqual(['menu:todo-standard']);
    expect(router.currentRoute.value.fullPath).toBe('/demo/todo-item');
    wrapper.unmount();
  },
);

it('refreshes menus without replacing open pages or the active tab', async () => {
  const menus = [
    {
      record: {
        id: 'new',
        title: '客户',
        schemeId: 's',
        moduleAlias: 'crm.customer',
        entryType: 'module',
        openMode: 'tab',
      },
      children: [],
    },
  ] as MenuTreeNode[];
  const { wrapper, navigation } = mountShellWithNavigation(async () => menus);
  await flushPromises();
  const before = wrapper.props('startup');
  await navigation()!.refreshMenus!();
  const after = wrapper.emitted('update:startup')!.at(-1)![0] as WorkbenchStartupState;
  expect(after.menus).toEqual(menus);
  expect(after.tabs).toBe(before.tabs);
  expect(after.activeTabKey).toBe(before.activeTabKey);
  wrapper.unmount();
});

it('rejects an old menu response after the session has changed', async () => {
  let resolve!: (nodes: MenuTreeNode[]) => void;
  const { wrapper, navigation } = mountShellWithNavigation(
    () =>
      new Promise((done) => {
        resolve = done;
      }),
  );
  await flushPromises();
  const pending = navigation()!.refreshMenus!();
  await wrapper.setProps({ startup: startup() });
  const rejection = expect(pending).rejects.toThrow('登录状态已变化');
  resolve([]);
  await rejection;
  wrapper.unmount();
});

it('provides a tab-scoped portal host to pages supplied through the public shell slot', async () => {
  const wrapper = mount(AppWorkbenchShell, {
    attachTo: document.body,
    props: { startup: startup(), location: tabs[0]!.fullPath },
    slots: { default: () => h(RecordDetailDrawer, { open: true, title: '采购办理' }) },
    global: {
      stubs: {
        ADrawer: { name: 'ADrawer', props: ['getContainer'], template: '<section><slot /></section>' },
      },
    },
  });
  await flushPromises();
  expect(wrapper.findComponent({ name: 'ADrawer' }).props('getContainer')).toBe(
    wrapper.get('.tab-panel-host').element,
  );
  expect(wrapper.findComponent(RecordDetailDrawer).exists()).toBe(true);
  wrapper.unmount();
});

it('lets an explicit tab rename replace a translated default title without changing page identity', async () => {
  const { wrapper, navigation } = mountShellWithNavigation();
  await flushPromises();
  await syncStartup(wrapper);
  const state = JSON.parse(JSON.stringify(wrapper.props('startup'))) as WorkbenchStartupState;
  const tab = state.tabs![0]!;
  tab.pageDescriptor = {
    ...tab.pageDescriptor!,
    title: '角色详情',
    titleText: createCodeTextPresentation(
      'platform.workspace-view.role-detail.title',
      '角色详情',
      platformLanguageContext,
    ),
  };
  await wrapper.setProps({ startup: state });
  const before = JSON.stringify(tab.pageDescriptor.target);
  navigation()?.setTabName?.(tab.instanceKey!, '角色详情');
  await syncStartup(wrapper);
  const renamed = wrapper.props('startup').tabs![0]!;
  expect(renamed.title).toBe('角色详情');
  expect(renamed.pageDescriptor?.title).toBe('角色详情');
  expect(renamed.pageDescriptor?.titleText).toBeUndefined();
  expect(renamed.key).toBe(tab.key);
  expect(JSON.stringify(renamed.pageDescriptor?.target)).toBe(before);
  wrapper.unmount();
});

it('forwards the host-owned employee name to the shared workbench account button', async () => {
  const wrapper = mount(AppWorkbenchShell, {
    props: { startup: startup(), location: '/a', currentUserEmployeeName: '张三' },
  });
  try {
    expect(wrapper.get('.user-meta strong').text()).toBe('tester');
    expect(wrapper.get('.user-meta small').text()).toBe('张三');
    await wrapper.setProps({ currentUserEmployeeName: undefined });
    expect(wrapper.get('.user-meta small').text()).toBe('业务用户');
  } finally {
    wrapper.unmount();
  }
});

it('renders reactive host actions before the account and keeps their navigation in the shell', async () => {
  let navigation: WorkbenchNavigation | undefined;
  const HostAction = defineComponent({
    props: { username: String },
    setup(props) {
      navigation = useWorkbenchNavigation();
      return () =>
        h(
          'button',
          {
            class: 'business-action',
            style: { color: 'red' },
            onClick: () => navigation?.openRoute('/business/report'),
          },
          props.username ?? 'guest',
        );
    },
  });
  const wrapper = mount(AppWorkbenchShell, {
    props: { startup: startup(), location: tabs[0]!.fullPath },
    slots: {
      'topbar-actions': ({ currentUser }) => h(HostAction, { username: currentUser?.username }),
    },
  });
  try {
    await flushPromises();
    const actions = wrapper.get('.topbar-business-actions');
    expect(actions.text()).toBe('tester');
    expect(actions.get('button').attributes('style')).toContain('color: red');
    expect(actions.element.nextElementSibling?.querySelector('.user-button')).toBe(
      wrapper.get('.user-button').element,
    );
    await actions.get('button').trigger('click');
    expect(wrapper.emitted('navigate')?.at(-1)?.[0]).toMatchObject({ mode: 'push' });
    expect(
      (wrapper.emitted('update:startup')?.at(-1)?.[0] as WorkbenchStartupState).tabs?.some((tab) =>
        tab.fullPath?.startsWith('/business/report'),
      ),
    ).toBe(true);
    const next = startup();
    next.session.currentUser.username = 'another-user';
    await wrapper.setProps({ startup: next });
    expect(actions.text()).toBe('another-user');
    expect(wrapper.emitted('userCommand')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});

it('leaves no business action container when the consumer provides no topbar slot', () => {
  const wrapper = mountShell();
  expect(wrapper.find('.topbar-business-actions').exists()).toBe(false);
  expect(wrapper.find('.user-button').exists()).toBe(true);
  wrapper.unmount();
});

it('owns standard account actions while delegating business commands and guarded logout to its host', async () => {
  const request = vi.fn(async ({ path }: { path: string }) =>
    path.endsWith('/capabilities') ? { canCreate: true } : path === '/iam.auth/access-tokens' ? [] : {},
  );
  const guard = vi.fn().mockResolvedValue(false);
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      location: '/a',
      accountContext: {
        http: { request: request as never },
        token: 'consumer-session',
        preferencePersistence: 'local',
      },
      accountMenu: {
        hiddenCommands: ['changePassword'],
        contributions: [{ key: 'business.help', title: 'Help' }],
      },
      beforeAccountCommand: guard,
    },
  });
  try {
    await flushPromises();
    const workbench = wrapper.findComponent(Workbench);
    const keys = workbench.props('managedAccountMenuItems')!.map((item) => item.key);
    expect(keys).toContain('accessTokens');
    expect(keys).not.toContain('changePassword');
    workbench.vm.$emit('userCommand', 'logout');
    await flushPromises();
    expect(wrapper.emitted('logout')).toBeUndefined();
    guard.mockResolvedValue(true);
    workbench.vm.$emit('userCommand', 'business.help');
    await flushPromises();
    expect(wrapper.emitted('userCommand')).toEqual([['business.help']]);
    workbench.vm.$emit('userCommand', 'logout');
    await flushPromises();
    expect(wrapper.emitted('logout')).toEqual([['requested']]);
  } finally {
    wrapper.unmount();
  }
});

it('protects account logout with sign-out wording before consulting the business guard', async () => {
  registerWorkspaceViewUnsavedState('menu:A', '草稿', () => true);
  const guard = vi.fn().mockResolvedValue(true);
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      location: '/a',
      accountContext: {
        http: { request: vi.fn().mockResolvedValue({ canCreate: false }) },
        token: 'consumer-session',
        preferencePersistence: 'local',
      },
      beforeAccountCommand: guard,
    },
  });
  try {
    await flushPromises();
    wrapper.findComponent(Workbench).vm.$emit('userCommand', 'logout');
    await flushPromises();
    expect(discardFeedback.confirm).toHaveBeenCalledWith(
      expect.objectContaining({ title: '退出登录', okText: '退出登录' }),
      expect.anything(),
    );
    expect(guard).not.toHaveBeenCalled();
    expect(wrapper.emitted('logout')).toBeUndefined();
  } finally {
    wrapper.unmount();
  }
});
