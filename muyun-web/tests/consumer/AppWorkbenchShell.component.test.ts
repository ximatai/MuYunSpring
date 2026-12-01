import {
  providePlatformTimeZoneContext,
  usePlatformTimeZoneContext,
  platformLanguageContext,
  createCodeTextPresentation,
  AppError,
  type HttpClient,
  type HttpRequestOptions,
} from '@muyun/web-core';
import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { createMemoryHistory, createRouter } from 'vue-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import type { AppWorkbenchNavigation } from '@/consumer/workbenchNavigation';
import Workbench from '@/platform-workbench/Workbench.vue';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import type { NotificationSection } from '@/platform-workbench/notificationSections';
import NotificationSourceConfigurationView from '@/views/NotificationSourceConfigurationView.vue';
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

it('provides the account time zone to hosted pages and falls back to the host on account change', async () => {
  const state = ref(startup());
  const Probe = defineComponent({
    setup() {
      const zone = usePlatformTimeZoneContext();
      return () => h('output', zone?.value);
    },
  });
  const wrapper = mount(
    defineComponent({
      setup() {
        providePlatformTimeZoneContext(ref('Europe/Paris'));
        return () =>
          h(
            AppWorkbenchShell,
            { startup: state.value, location: tabs[0]!.fullPath },
            { default: () => h(Probe) },
          );
      },
    }),
  );
  await flushPromises();
  expect(wrapper.get('output').text()).toBe('Europe/Paris');
  state.value.session = { currentUser: { userId: 'reader', system: false, timeZone: 'Asia/Shanghai' } };
  await flushPromises();
  expect(wrapper.get('output').text()).toBe('Asia/Shanghai');
  wrapper.unmount();
});

function businessNotificationFixture() {
  const loadCount = vi.fn(async () => 7);
  const loadItems = vi.fn(async () => [{ key: 'urgent', title: 'Registered list item' }]);
  const countFromConfiguration = vi.fn(async () => 3);
  const section: NotificationSection = {
    key: 'business.safety',
    title: 'Business default',
    iconName: 'safety',
    countLabel: () => 'Pending',
    loadCount,
    loadItems,
    configuration: {
      counts: { pending: { loadCount: countFromConfiguration } },
      displays: { standard: { loadItems } },
    },
  };
  const snapshot = (title: string) => ({
    version: 1,
    order: [section.key],
    business: {
      [section.key]: { title, enabled: true, countTarget: 'pending', displayTarget: 'standard' },
    },
    choices: [
      {
        key: section.key,
        counts: [{ id: 'pending', label: 'Pending' }],
        displays: [{ id: 'standard', label: 'Standard', mode: 'LIST' }],
      },
    ],
  });
  return { section, snapshot, loadCount, loadItems, countFromConfiguration };
}

it('discards notification settings, drafts and late replies when the host replaces a same-user session', async () => {
  const { section, snapshot, loadCount } = businessNotificationFixture();
  const builtIn: NotificationSection = {
    ...section,
    key: 'platform.internal_mail',
    title: 'Internal mail',
    configuration: undefined,
    loadCount: async () => 1,
  };
  const requests: {
    type: string;
    signal: AbortSignal;
    resolve(response: unknown): void;
  }[] = [];
  const http: HttpClient = {
    request<T>({ path, method, signal }: HttpRequestOptions): Promise<T> {
      const type = method === 'PUT' ? 'save' : path.endsWith('/effective') ? 'effective' : 'management';
      return new Promise((resolve) =>
        requests.push({
          type,
          signal: signal!,
          resolve: (response) => resolve(response as T),
        }),
      );
    },
  };
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      location: tabs[0]!.fullPath,
      notificationConfigurationHttp: http,
      notificationSections: [builtIn, section],
    },
    slots: { default: () => h(NotificationSourceConfigurationView) },
  });
  const request = (type: string, index: number) =>
    requests.filter((request) => request.type === type)[index]!;
  const titles = () =>
    wrapper
      .findComponent(WorkbenchNotifications)
      .props('sections')
      .map(({ title }) => title);
  const button = (name: string) => wrapper.findAll('button').find((element) => element.text() === name)!;
  const firstRow = () => wrapper.findAll('[role="row"]')[1]!.text();
  try {
    await flushPromises();
    request('management', 0).resolve(snapshot('Session one'));
    request('effective', 0).resolve(snapshot('Session one'));
    await flushPromises();
    expect(titles()).toEqual(['Session one', 'Internal mail']);
    expect(firstRow()).toContain('Session one');

    await wrapper.get('button[aria-label="上移 Internal mail"]').trigger('click');
    expect(firstRow()).toContain('Internal mail');
    await button('保存配置').trigger('click');
    expect(request('save', 0).signal.aborted).toBe(false);

    await wrapper.setProps({ startup: { ...wrapper.props('startup'), session: startup().session } });
    await flushPromises();
    expect(request('save', 0).signal.aborted).toBe(true);
    expect(titles()).toEqual(['Internal mail']);
    expect(wrapper.findAll('[role="row"]')).toHaveLength(0);
    expect(request('management', 1).signal.aborted).toBe(false);
    expect(request('effective', 1).signal.aborted).toBe(false);

    await wrapper.setProps({ startup: { ...wrapper.props('startup'), session: startup().session } });
    await flushPromises();
    expect(request('management', 1).signal.aborted).toBe(true);
    expect(request('effective', 1).signal.aborted).toBe(true);
    request('management', 2).resolve(snapshot('Session three'));
    request('effective', 2).resolve(snapshot('Session three'));
    await flushPromises();

    request('save', 0).resolve(snapshot('Stale save'));
    request('management', 1).resolve(snapshot('Stale editor'));
    request('effective', 1).resolve(snapshot('Stale runtime'));
    await flushPromises();

    expect(titles()).toEqual(['Session three', 'Internal mail']);
    expect(firstRow()).toContain('Session three');
    expect(button('保存配置').attributes('disabled')).toBeDefined();
    expect(wrapper.text()).not.toContain('配置已保存');
    expect(requests.filter(({ type }) => type === 'effective')).toHaveLength(3);
    expect(loadCount).not.toHaveBeenCalled();
  } finally {
    wrapper.unmount();
  }
});

it.each(['missing endpoint', 'no configuration client'] as const)(
  'shows built-in and legacy notification sections without mounting managed handlers when there is %s',
  async (scenario) => {
    const managed = businessNotificationFixture();
    const loadLegacyCount = vi.fn(async () => 2);
    const loadLegacyItems = vi.fn(async () => [{ key: 'report', title: 'Legacy report' }]);
    const legacy: NotificationSection = {
      key: 'business.legacy',
      title: 'Legacy',
      iconName: 'notification',
      countLabel: () => 'Pending',
      loadCount: loadLegacyCount,
      loadItems: loadLegacyItems,
    };
    const loadPlatformCount = vi.fn(async () => 1);
    const platform: NotificationSection = {
      ...legacy,
      key: 'platform.internal_mail',
      title: 'Internal mail',
      loadCount: loadPlatformCount,
    };
    const request = vi.fn(async () => {
      throw new AppError('Endpoint not found', { status: 404 });
    });
    const wrapper = mount(AppWorkbenchShell, {
      attachTo: document.body,
      props: {
        startup: startup(),
        location: tabs[0]!.fullPath,
        notificationConfigurationHttp: scenario === 'missing endpoint' ? { request } : undefined,
        notificationSections: [managed.section, legacy, platform],
      },
      global: {
        stubs: {
          UiPopover: {
            name: 'UiPopover',
            props: ['open'],
            emits: ['update:open'],
            template: '<div><slot /><slot v-if="open" name="content" /></div>',
          },
        },
      },
    });
    try {
      await flushPromises();
      const bell = wrapper.findComponent(WorkbenchNotifications);
      expect(bell.props('sections').map(({ key }) => key)).toEqual([legacy.key, platform.key]);
      bell.findComponent({ name: 'UiPopover' }).vm.$emit('update:open', true);
      await flushPromises();
      expect(document.body.textContent).toContain('Legacy report');
      expect(loadLegacyCount).toHaveBeenCalled();
      expect(loadLegacyItems).toHaveBeenCalled();
      expect(loadPlatformCount).toHaveBeenCalled();
      expect(request).toHaveBeenCalledTimes(scenario === 'missing endpoint' ? 1 : 0);
      expect(managed.loadCount).not.toHaveBeenCalled();
      expect(managed.countFromConfiguration).not.toHaveBeenCalled();
      expect(managed.loadItems).not.toHaveBeenCalled();
    } finally {
      wrapper.unmount();
    }
  },
);

it('reconciles effective notification sources on same-session reconnect', async () => {
  const { section, snapshot, countFromConfiguration } = businessNotificationFixture();
  const hiddenCount = vi.fn(async () => 1);
  const hidden = { ...section, key: 'business.hidden', isVisible: () => false };
  const unauthorized = { ...section, key: 'business.unauthorized' };
  const request = vi.fn<HttpClient['request']>();
  const settings = (title: string) => {
    const effective = snapshot(title);
    const setting = effective.business[section.key]!;
    return {
      ...effective,
      business: {
        ...effective.business,
        [hidden.key]: setting,
        [unauthorized.key]: { ...setting, countTarget: 'not-installed' },
      },
    };
  };
  hidden.configuration = {
    counts: { pending: { loadCount: hiddenCount } },
    displays: section.configuration!.displays,
  };
  request
    .mockRejectedValueOnce(new AppError('Unavailable', { status: 503 }))
    .mockResolvedValueOnce(settings('Recovered configuration'))
    .mockResolvedValueOnce(settings('Updated elsewhere'));
  const unmatchedArrivals = [hidden, unauthorized].map(({ key }) => ({
    id: key,
    code: 'arrived',
    title: key,
    content: 'This source is unavailable',
    sectionKey: key,
    dismissible: true,
    actions: [],
  }));
  const wrapper = mount(AppWorkbenchShell, {
    props: {
      startup: startup(),
      location: tabs[0]!.fullPath,
      realtimeStatus: 'connected',
      notificationConfigurationHttp: {
        request: <T>(options: HttpRequestOptions) => request(options) as Promise<T>,
      },
      notificationSections: [section, hidden, unauthorized],
      businessNotifications: {
        notifications: unmatchedArrivals,
        liveNotifications: unmatchedArrivals,
        executeAction: vi.fn(),
        dismiss: vi.fn(),
      },
    },
  });
  try {
    await flushPromises();
    expect(request).toHaveBeenCalledTimes(1);
    expect(wrapper.find('.notification-trigger-button').exists()).toBe(false);
    await wrapper.setProps({ realtimeStatus: 'disconnected' });
    await wrapper.setProps({ realtimeStatus: 'connected' });
    await flushPromises();
    expect(countFromConfiguration).toHaveBeenCalled();
    const bell = wrapper.getComponent(WorkbenchNotifications);
    expect(bell.props('sections').map(({ title }) => title)).toContain('Recovered configuration');
    expect(bell.props('sections').map(({ key }) => key)).not.toContain(unauthorized.key);
    expect(hiddenCount).not.toHaveBeenCalled();

    await wrapper.setProps({ realtimeStatus: 'disconnected' });
    await wrapper.setProps({ realtimeStatus: 'connected' });
    await flushPromises();
    expect(bell.props('sections').map(({ title }) => title)).toContain('Updated elsewhere');
    expect(wrapper.findAll('.notification-trigger-button')).toHaveLength(1);
    expect(wrapper.find('.business-notification-panel').exists()).toBe(false);
    expect(request).toHaveBeenCalledTimes(3);
  } finally {
    wrapper.unmount();
  }
});

it.each(['changed', 'unchanged', 'disabled', 'session replaced', 'temporary failure'] as const)(
  'calibrates a rejected standard notification snapshot once when configuration is %s',
  async (scenario) => {
    const key = 'business.safety_alert';
    const base = '/platform.notification_source_configuration';
    const originalTarget = `${base}/standard/${key}/pending/recent`;
    const updatedTarget = `${base}/standard/${key}/urgent/summary`;
    const original = {
      order: [key],
      business: { [key]: { enabled: true, countTarget: 'pending', displayTarget: 'recent' } },
      standard: { [key]: { appearance: { title: '安全帽告警', icon: 'safety' }, countLabel: '待处置' } },
    };
    const updated = {
      ...original,
      business: { [key]: { enabled: true, countTarget: 'urgent', displayTarget: 'summary' } },
      standard: { [key]: { ...original.standard[key], countLabel: '高优先级' } },
    };
    let changedElsewhere = false;
    let completeEffective!: (settings: unknown) => void;
    let failEffective!: (error: AppError) => void;
    let pendingEffective = new Promise((resolve, reject) => {
      completeEffective = resolve;
      failEffective = reject;
    });
    const fetchEffective = vi.fn<(path: string) => Promise<unknown>>(() =>
      changedElsewhere ? pendingEffective : Promise.resolve(original),
    );
    const denied = new AppError('The current account cannot use this notification source target.', {
      status: 403,
    });
    let failDelayedCount: (() => void) | undefined;
    const deny = vi.fn<(path: string) => Promise<never>>(async (path) => {
      if (scenario === 'temporary failure' && path.endsWith('/count') && !failDelayedCount) {
        return new Promise((_, reject) => (failDelayedCount = () => reject(denied)));
      }
      throw denied;
    });
    const http: HttpClient = {
      async request<T>({ path }: HttpRequestOptions): Promise<T> {
        if (path === base + '/effective') return (await fetchEffective(path)) as T;
        if (path === updatedTarget + '/count') return { count: 7 } as T;
        if (path === updatedTarget + '/items') return [{ key: 'urgent', title: '高优先级告警摘要' }] as T;
        if (changedElsewhere) return deny(path);
        if (path === originalTarget + '/count') return { count: 2 } as T;
        throw new Error(path);
      },
    };
    const wrapper = mount(AppWorkbenchShell, {
      props: { startup: startup(), location: tabs[0]!.fullPath, notificationConfigurationHttp: http },
    });
    const trigger = () => wrapper.find('.notification-trigger-button');
    const retryCount = () =>
      document.querySelector<HTMLButtonElement>('.notification-count-status button')!.click();
    const openBell = () =>
      wrapper
        .getComponent(WorkbenchNotifications)
        .findComponent({ name: 'UiPopover' })
        .vm.$emit('update:open', true);
    try {
      await flushPromises();
      expect(trigger().attributes('aria-label')).toBe('消息通知，共 2 项');
      changedElsewhere = true;
      openBell();
      await vi.waitFor(() => {
        expect(deny).toHaveBeenCalledWith(originalTarget + '/items');
        expect(deny).toHaveBeenCalledWith(originalTarget + '/count');
      });
      expect(fetchEffective).toHaveBeenCalledTimes(2);

      if (scenario === 'temporary failure') {
        failEffective(new AppError('Unavailable', { status: 503 }));
        await flushPromises();
        failDelayedCount!();
        await flushPromises();
        expect(trigger().attributes('aria-label')).toContain('部分数量暂不可用');
        expect(fetchEffective).toHaveBeenCalledTimes(2);

        pendingEffective = Promise.resolve(updated);
        retryCount();
        await vi.waitFor(() => expect(trigger().attributes('aria-label')).toBe('消息通知，共 7 项'));
        expect(document.body.textContent).toContain('高优先级告警摘要');
        expect(fetchEffective).toHaveBeenCalledTimes(3);
        return;
      }

      if (scenario === 'session replaced') {
        const completePreviousSession = completeEffective;
        changedElsewhere = false;
        // The host returns the same snapshot object for a replacement session.
        await wrapper.setProps({ startup: startup() });
        completePreviousSession(updated);
        await flushPromises();
        expect(trigger().attributes('aria-label')).toBe('消息通知，共 2 项');
        expect(trigger().attributes('aria-expanded')).toBe('false');
        expect(fetchEffective).toHaveBeenCalledTimes(3);

        changedElsewhere = true;
        pendingEffective = new Promise((resolve) => (completeEffective = resolve));
        openBell();
        await vi.waitFor(() => expect(fetchEffective).toHaveBeenCalledTimes(4));
        completeEffective(updated);
        await flushPromises();
        expect(trigger().attributes('aria-label')).toBe('消息通知，共 7 项');
        expect(document.body.textContent).toContain('高优先级告警摘要');
        return;
      }

      completeEffective(
        scenario === 'changed'
          ? updated
          : scenario === 'disabled'
            ? {
                ...original,
                business: { [key]: { ...original.business[key], enabled: false } },
                standard: {},
              }
            : original,
      );
      await flushPromises();
      if (scenario === 'changed') {
        expect(trigger().attributes('aria-label')).toBe('消息通知，共 7 项');
        expect(document.body.textContent).toContain('高优先级告警摘要');
      } else if (scenario === 'disabled') {
        expect(trigger().exists()).toBe(false);
      } else {
        expect(trigger().attributes('aria-label')).toContain('部分数量暂不可用');
        retryCount();
        await vi.waitFor(() => expect(deny).toHaveBeenCalledTimes(3));
        expect(trigger().attributes('aria-label')).toContain('部分数量暂不可用');
      }
      expect(fetchEffective).toHaveBeenCalledTimes(2);
    } finally {
      wrapper.unmount();
    }
  },
);

it.each(['replace', 'remove and restore', 'change session scope', 'expire'] as const)(
  'keeps the current instant reminder actionable after an older request completes (%s)',
  async (scenario) => {
    const action = {
      key: 'process',
      kind: 'record' as const,
      label: 'Process',
      moduleAlias: 'business.device',
      recordId: 'device',
      actionCode: 'process',
      arguments: { operation: 'first' },
      dismissOnSuccess: true,
    };
    const original = {
      id: 'reused',
      code: 'process',
      title: '原始提醒',
      content: '原始内容',
      dismissible: true,
      actions: [action],
      expiresAt: scenario === 'expire' ? new Date(Date.now() + 60_000).toISOString() : undefined,
    };
    const replacement = {
      ...original,
      title: '当前提醒',
      actions:
        scenario === 'replace'
          ? [{ ...action, arguments: { operation: 'second' }, dismissOnSuccess: false }]
          : [action],
    };
    let finishOld: (result: boolean) => void = () => {};
    let finishNew: (result: boolean) => void = () => {};
    const executeAction = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<boolean>((resolve) => {
            finishOld = resolve;
          }),
      )
      .mockImplementationOnce(
        () =>
          new Promise<boolean>((resolve) => {
            finishNew = resolve;
          }),
      )
      .mockResolvedValueOnce(true);
    const dismiss = vi.fn();
    const hostNotices = (notifications: (typeof original)[]) => ({
      notifications,
      liveNotifications: [],
      executeAction,
      dismiss,
    });
    const wrapper = mount(AppWorkbenchShell, {
      attachTo: document.body,
      props: {
        startup: startup(),
        location: tabs[0]!.fullPath,
        businessNotifications: hostNotices([original]),
      },
      global: {
        stubs: {
          UiPopover: {
            name: 'UiPopover',
            props: ['open'],
            emits: ['update:open'],
            template: '<div><slot /><slot v-if="open" name="content" /></div>',
          },
        },
      },
    });
    const open = async () => {
      wrapper
        .getComponent(WorkbenchNotifications)
        .findComponent({ name: 'UiPopover' })
        .vm.$emit('update:open', true);
      await flushPromises();
    };
    const process = () => wrapper.findAll('button').find((button) => button.text() === 'Process')!;
    try {
      await open();
      await process().trigger('click');
      expect(process().attributes('disabled')).toBeDefined();
      if (scenario === 'expire') {
        vi.setSystemTime(Date.now() + 60_000);
        finishOld(true);
        await flushPromises();
        expect(dismiss).not.toHaveBeenCalled();
        return;
      }
      if (scenario === 'remove and restore')
        await wrapper.setProps({ businessNotifications: hostNotices([]) });
      if (scenario === 'change session scope') await wrapper.setProps({ notificationScopeKey: 'other' });
      await wrapper.setProps({ businessNotifications: hostNotices([replacement]) });
      await open();
      expect(wrapper.text()).toContain('当前提醒');
      expect(process().attributes('disabled')).toBeUndefined();
      await process().trigger('click');
      finishOld(true);
      await flushPromises();
      expect(dismiss).not.toHaveBeenCalled();
      expect(process().attributes('disabled')).toBeDefined();
      finishNew(false);
      await flushPromises();
      expect(process().attributes('disabled')).toBeUndefined();
      await process().trigger('click');
      await flushPromises();
      expect(executeAction).toHaveBeenCalledTimes(3);
      expect(process().attributes('disabled')).toBeDefined();
    } finally {
      vi.useRealTimers();
      wrapper.unmount();
    }
  },
);
