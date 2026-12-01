import { mount } from '@vue/test-utils';
import { defineComponent, h, ref, type FunctionalComponent } from 'vue';
import { expect, it, vi } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import {
  AppError,
  configureModuleContext,
  providePlatformTimeZoneContext,
  type HttpClient,
  type HttpRequestOptions,
  type NotificationSectionChangeHandler,
} from '@muyun/web-core';
import type { MenuTreeNode, PageDescriptor, WorkbenchStartupState } from '@muyun/web-contracts';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import WorkbenchOutlet from '@/platform-workbench/WorkbenchOutlet.vue';
import { configureWorkspaceViewContributions } from '@/platform-workbench/workspaceViews';
import { provideWorkbenchNavigation } from '@/platform-workbench/workbenchNavigation';
import { UiSidePanelHost } from '@muyun/vue-ui-antdv';
import NotificationSourceConfigurationView from '@/views/NotificationSourceConfigurationView.vue';
import type {
  NotificationSection,
  NotificationSectionItem,
  NotificationSectionPanelProps,
} from '@/platform-workbench/notificationSections';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import {
  provideNotificationSourceConfiguration,
  type NotificationSourceManagement,
  type NotificationSourceSave,
} from '@/platform-workbench/notificationSourceConfiguration';
import '@/styles.css';

it('opens an authorized notification record and a registered review tab, and discards stale selections', async () => {
  const moduleAlias = 'demo.inspection';
  const source = 'demo.inspection_pending';
  const workspaceView = 'demo.inspection-review';
  const route = '/_platform/workspace/inspection-review';
  const plain = { key: '1', title: 'Inspection north', target: { moduleAlias, recordId: 'north' } };
  const review = {
    key: '2',
    title: 'Inspection south',
    target: { moduleAlias, recordId: 'south', workspaceView },
  };
  const unavailable = {
    key: '3',
    title: 'Unknown view',
    target: { moduleAlias, recordId: 'north', workspaceView: 'missing-review' },
  };
  const unsafe = { key: '4', title: 'Summary only', route: '/unregistered' };
  let rows: NotificationSectionItem[] = [plain, review, unavailable, unsafe];
  let delayNext = false;
  let release: (() => void) | undefined;
  let pendingSignal: AbortSignal | undefined;
  const openedRecords: string[] = [];
  const http: HttpClient = {
    async request<T>({ path, signal }: HttpRequestOptions): Promise<T> {
      if (path.endsWith('/effective'))
        return {
          order: [source],
          business: { [source]: { enabled: true, countTarget: 'pending', displayTarget: 'latest' } },
          standard: {
            [source]: { appearance: { title: 'Inspections', icon: 'safety' }, countLabel: 'Pending' },
          },
        } as T;
      if (path.endsWith('/count')) return { count: rows.length } as T;
      if (path.endsWith('/items')) {
        const snapshot = rows;
        if (delayNext) {
          delayNext = false;
          pendingSignal = signal;
          await new Promise<void>((resolve) => {
            release = resolve;
          });
        }
        return snapshot as T;
      }
      if (path.endsWith('/view/north')) {
        openedRecords.push(path);
        return { id: 'north', title: 'North record from authorized read' } as T;
      }
      if (path.endsWith('/context') || path.endsWith('/view-context'))
        return {
          moduleAlias,
          title: 'Inspections',
          capabilities: [],
          abilities: ['crud'],
          actions: [{ actionCode: 'view', authorized: true }],
        } as T;
      return { actions: [] } as T;
    },
  };
  configureModuleContext({ http });
  const ReviewView = defineComponent({
    props: { recordId: { type: String, required: true } },
    setup: (props) => () => h('div', `Reviewing ${props.recordId}`),
  });
  configureWorkspaceViewContributions(source, [
    {
      type: workspaceView,
      route,
      moduleAlias,
      component: ReviewView,
      presentations: ['tab'],
      parse: ({ recordId }) => (typeof recordId === 'string' ? { recordId } : undefined),
      titleOf: () => 'Review inspection',
    },
  ]);
  const state = ref<WorkbenchStartupState>({
    session: { currentUser: { userId: 'inspector', tenantId: 'plant', system: false } },
    menus: [
      {
        record: {
          id: 'inspection-menu',
          schemeId: 'demo',
          title: 'Inspections',
          moduleAlias,
          entryType: 'module',
          openMode: 'tab',
        },
        children: [],
      },
    ],
    tabs: [],
  });
  const location = ref('/');
  const scopeKey = ref(1);
  const shell = defineComponent({
    setup: () => () =>
      h(
        AppWorkbenchShell,
        {
          startup: state.value,
          location: location.value,
          notificationScopeKey: scopeKey.value,
          notificationConfigurationHttp: http,
          'onUpdate:startup': (next) => {
            state.value = next;
          },
          onNavigate: (next) => {
            location.value = next.url;
          },
        },
        {
          default: ({ pageDescriptor }: { pageDescriptor?: PageDescriptor }) =>
            h(WorkbenchOutlet, { descriptor: pageDescriptor }),
        },
      ),
  });
  const notifications = page.getByRole('button', { name: /^消息通知，共/ });
  const dialog = page.getByRole('dialog', { name: '消息通知' });
  const wrapper = mount(shell, { attachTo: document.body });
  try {
    await notifications.click();
    await expect.element(dialog.getByText('Unknown view')).toBeVisible();
    await expect.element(dialog.getByRole('button', { name: 'Unknown view' })).not.toBeInTheDocument();
    await expect.element(dialog.getByRole('button', { name: 'Summary only' })).not.toBeInTheDocument();
    await dialog.getByRole('button', { name: plain.title }).click();
    await expect.element(page.getByText('North record from authorized read', { exact: true })).toBeVisible();
    expect(openedRecords).toEqual(['/demo.inspection/view/north']);
    const recordUrl = new URL(location.value, 'http://localhost');
    expect(recordUrl.pathname).toBe('/demo/inspection');
    expect(Object.fromEntries(recordUrl.searchParams)).toEqual({ mode: 'detail', recordId: 'north' });
    await expect.element(dialog).not.toBeInTheDocument();

    await notifications.click();
    await dialog.getByRole('button', { name: review.title }).click();
    await expect.element(page.getByText('Reviewing south')).toBeVisible();
    expect(new URL(location.value, 'http://localhost').pathname).toBe(route);
    expect(state.value.tabs).toHaveLength(2);
    const reviewTab = state.value.activeTabKey;
    await notifications.click();
    await dialog.getByRole('button', { name: review.title }).click();
    await expect.element(dialog).not.toBeInTheDocument();
    expect(state.value.activeTabKey).toBe(reviewTab);
    expect(state.value.tabs).toHaveLength(2);

    await notifications.click();
    rows = [{ key: plain.key, title: plain.title }, review, unavailable, unsafe];
    await dialog.getByRole('button', { name: plain.title }).click();
    await expect.element(dialog.getByText(plain.title)).toBeVisible();
    await expect.element(dialog.getByRole('button', { name: plain.title })).not.toBeInTheDocument();
    expect(state.value.activeTabKey).toBe(reviewTab);

    delayNext = true;
    await dialog.getByRole('button', { name: review.title }).click();
    await expect.poll(() => pendingSignal?.aborted).toBe(false);
    scopeKey.value += 1;
    await expect.poll(() => pendingSignal?.aborted).toBe(true);
    release?.();
    await expect.element(dialog).not.toBeInTheDocument();
    expect(state.value.tabs).toHaveLength(2);
  } finally {
    release?.();
    wrapper.unmount();
    configureWorkspaceViewContributions(source, []);
  }
});

it('previews ordered drafts safely, applies and cancels drawer edits, and keeps a conflicting draft', async () => {
  const mail = 'platform.internal_mail';
  const announcement = 'platform.announcement_board.pending';
  const workflow = 'iam.workflow_workbench.todo';
  const reminders = 'platform.retained_reminder.pending';
  const business = 'business.safety_alert';
  const withdrawn = 'business.withdrawn';
  const reduced = 'business.reduced';
  const initialOrder = [mail, announcement, workflow, reminders, business, withdrawn, reduced];
  const loadCount = vi.fn(async () => 0);
  const loadItems = vi.fn(async () => []);
  const loadUrgent = vi.fn(async () => 2);
  const showRuntime = ref(false);
  const mapPanel: FunctionalComponent<NotificationSectionPanelProps> = () => 'Live map';
  mapPanel.props = ['context', 'refreshRevision', 'invalidate'];
  const source = (
    key: string,
    title: string,
    iconName: NotificationSection['iconName'],
  ): NotificationSection => ({ key, title, iconName, loadCount, loadItems, countLabel: () => '待关注' });
  const sections = [
    source(mail, '站内信', 'mail'),
    { ...source(announcement, '公告栏', 'announcement'), route: '/platform/announcements' },
    source(workflow, '流程待办', 'check'),
    source(reminders, '业务提醒', 'notification'),
    {
      ...source(business, '安全帽告警', 'safety'),
      configuration: {
        counts: { pending: { loadCount }, urgent: { loadCount: loadUrgent } },
        displays: { alerts: { loadItems }, map: { component: mapPanel } },
      },
    },
  ];
  const businessSource = sections.at(-1)!;
  sections.push(
    { ...businessSource, key: withdrawn, title: '撤回授权来源' },
    { ...businessSource, key: reduced, title: '选项缩减来源' },
  );
  let settings: NotificationSourceManagement = {
    version: 0,
    order: initialOrder,
    business: {
      [business]: { enabled: true, title: null, icon: null, countTarget: 'pending', displayTarget: 'alerts' },
    },
    choices: [
      {
        key: business,
        counts: [
          { id: 'pending', label: '待处置告警' },
          { id: 'urgent', label: '高优先级告警' },
        ],
        displays: [
          { id: 'alerts', label: '当前告警', mode: 'LIST' },
          { id: 'map', label: '安全巡检看板', mode: 'COMPONENT' },
        ],
      },
    ],
  };
  const baseSetting = settings.business[business]!;
  settings.business[withdrawn] = { ...baseSetting, enabled: false };
  settings.business[reduced] = { ...baseSetting, countTarget: 'urgent', enabled: false };
  const businessChoices = settings.choices[0]!;
  settings.choices.push({ ...businessChoices, key: withdrawn }, { ...businessChoices, key: reduced });
  const writes: NotificationSourceSave[] = [];
  let failNext = true;
  async function request<T>({ path, method, body }: HttpRequestOptions): Promise<T> {
    if (method === 'PUT') {
      const save = JSON.parse(JSON.stringify(body)) as NotificationSourceSave;
      writes.push(save);
      if (failNext) {
        settings = {
          ...settings,
          version: 1,
          order: settings.order.filter((key) => key !== withdrawn),
          business: {
            [business]: baseSetting,
            [reduced]: { ...baseSetting, countTarget: null, displayTarget: null, enabled: false },
          },
          choices: [
            businessChoices,
            {
              ...businessChoices,
              key: reduced,
              counts: businessChoices.counts.filter(({ id }) => id !== 'urgent'),
            },
          ],
        };
        failNext = false;
        throw new AppError('Concurrent edit', { status: 409 });
      }
      settings = { ...settings, ...save, business: { ...settings.business, ...save.business }, version: 2 };
      return { changeSetId: 'configuration-save', data: settings } as T;
    }
    if (path.includes('notification_source_configuration')) return settings as T;
    throw new Error(path);
  }
  const shell = defineComponent({
    setup() {
      providePlatformTimeZoneContext(ref('Asia/Shanghai'));
      const session = {
        currentUser: { userId: 'manager', username: '林岚', tenantId: 'site', system: false },
      };
      const configuration = provideNotificationSourceConfiguration({
        http: () => ({ request }),
        sections: () => sections,
        session: () => session,
        sessionScope: () => undefined,
      });
      return () =>
        h(
          UiSidePanelHost,
          {
            style: 'height: 100vh; overflow: auto; background: var(--muyun-selected)',
          },
          () =>
            showRuntime.value
              ? h(WorkbenchNotifications, {
                  session,
                  menus: [],
                  sections: configuration.displayed.value,
                  connected: false,
                })
              : h(NotificationSourceConfigurationView),
        );
    },
  });

  await page.viewport(1536, 920);
  const wrapper = mount(shell, { attachTo: document.body });
  try {
    const saveButton = page.getByRole('button', { name: '保存配置', exact: true });
    const preview = page.getByRole('region', { name: /面板预览/ });
    const previewTabs = preview.getByRole('group', { name: '消息通知' });
    const row = page.getByRole('row').filter({ hasText: '安全帽告警' });
    await expect.element(preview.getByText('2026-11-28 09:40')).toBeVisible();
    await expect.element(preview.getByRole('button', { name: '冬季施工现场安全巡查要求' })).toBeVisible();
    const viewAll = preview.getByRole('button', { name: '查看全部' });
    await expect.element(viewAll).toBeVisible();
    await previewTabs.getByRole('button', { name: '业务提醒' }).click();
    await expect.element(viewAll).not.toBeInTheDocument();
    await previewTabs.getByRole('button', { name: '公告栏' }).click();
    await expect.element(saveButton).toBeDisabled();
    await expect
      .element(page.getByRole('row').filter({ hasText: '站内信' }).getByText('平台管理'))
      .toBeVisible();
    expect(page.getByRole('switch').elements()).toHaveLength(3);
    await page.screenshot({ path: '../../test-results/notification-sources-desktop.png' });

    // Moving a grip updates table order and the same notification layout.
    const transfer = new DataTransfer();
    const grip = row.getByRole('button', { name: '调整 安全帽告警 的顺序' }).element();
    const firstRow = page.getByRole('row').filter({ hasText: '站内信' }).element();
    grip.dispatchEvent(new DragEvent('dragstart', { bubbles: true, dataTransfer: transfer }));
    firstRow.dispatchEvent(new DragEvent('dragover', { bubbles: true, dataTransfer: transfer }));
    firstRow.dispatchEvent(new DragEvent('drop', { bubbles: true, dataTransfer: transfer }));
    await expect
      .poll(() => previewTabs.getByRole('button').elements()[0]?.getAttribute('aria-label'))
      .toBe('安全帽告警');

    await row.getByRole('button', { name: '编辑 安全帽告警' }).click();
    const title = page.getByRole('textbox', { name: '显示名称' });
    await expect.element(title).toBeVisible();
    await page.screenshot({ path: '../../test-results/notification-sources-drawer.png' });
    await title.fill('应保留原名');
    await page.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect.element(row.getByText('安全帽告警')).toBeVisible();

    await row.getByRole('button', { name: '编辑 安全帽告警' }).click();
    await title.fill('现场巡检告警');
    await page.getByText('待处置告警', { exact: true }).click();
    await page.getByText('高优先级告警', { exact: true }).click();
    await page.getByText('标准列表 · 当前告警', { exact: true }).click();
    await page.getByText('宿主组件 · 安全巡检看板', { exact: true }).click();
    await page.getByRole('button', { name: /^应\s*用$/ }).click();
    const alertTab = previewTabs.getByRole('button', { name: '现场巡检告警' });
    await alertTab.click();
    await expect.element(alertTab).toHaveAttribute('aria-description', '高优先级告警 1');
    await expect.element(preview.getByText('高优先级告警', { exact: true })).not.toBeInTheDocument();
    await expect.element(preview.getByText(/宿主组件 · 安全巡检看板/)).toBeVisible();
    await expect.element(page.getByText('Live map')).not.toBeInTheDocument();
    expect(writes).toHaveLength(0);
    const enabled = page.getByRole('switch', { name: '启用 现场巡检告警' });
    await enabled.click();
    await expect.element(previewTabs.getByRole('button', { name: '现场巡检告警' })).not.toBeInTheDocument();
    await enabled.click();

    await page.getByRole('switch', { name: '启用 撤回授权来源' }).click();
    await page.getByRole('switch', { name: '启用 选项缩减来源' }).click();
    await saveButton.click();
    await expect.element(page.getByText(/草稿已保留/)).toBeVisible();
    await expect.element(previewTabs.getByRole('button', { name: '现场巡检告警' })).toBeVisible();
    await page.getByRole('button', { name: '保留草稿并加载新版本' }).click();
    const removedDrafts = page.getByText(/2 项草稿因来源或选项不可用已移除/).query() !== null;
    await expect.element(page.getByRole('row').filter({ hasText: '撤回授权来源' })).not.toBeInTheDocument();
    await saveButton.click();
    await expect.element(page.getByText('配置已保存')).toBeVisible();
    expect(writes.map(({ version }) => version)).toEqual([0, 1]);
    expect(writes[1]?.order[0]).toBe(business);
    expect(Object.keys(writes[0]!.business)).toEqual([business, withdrawn, reduced]);
    expect(Object.keys(writes[1]!.business)).toEqual([business]);
    expect(removedDrafts).toBe(true);
    expect(writes[1]?.order).not.toContain(withdrawn);
    expect(writes[1]?.business[business]?.title).toBe('现场巡检告警');
    expect(writes[1]?.business[business]?.countTarget).toBe('urgent');
    expect(writes[1]?.business[business]?.displayTarget).toBe('map');
    expect(loadCount).not.toHaveBeenCalled();
    expect(loadUrgent).not.toHaveBeenCalled();
    expect(loadItems).not.toHaveBeenCalled();

    await page.viewport(390, 890);
    expect(document.querySelector('main')!.scrollWidth).toBeLessThanOrEqual(390);
    await page.screenshot({ path: '../../test-results/notification-sources-mobile.png' });

    showRuntime.value = true;
    await page.getByRole('button', { name: '消息通知，共 2 项' }).click();
    await expect.element(page.getByRole('heading', { name: '现场巡检告警' })).toBeVisible();
    await expect.element(page.getByText('Live map')).toBeVisible();
    expect(loadUrgent).toHaveBeenCalled();
    expect(loadItems).not.toHaveBeenCalled();
  } finally {
    wrapper.unmount();
  }
});

it('discovers a server-only alert source and reuses the same selected display in preview and runtime', async () => {
  const key = 'business.safety_alert';
  const path = '/platform.notification_source_configuration';
  const mail: NotificationSection = {
    key: 'platform.internal_mail',
    title: '站内信',
    iconName: 'mail',
    countLabel: () => '未读',
    loadCount: async () => 0,
    loadItems: async () => [],
  };
  const choices: NotificationSourceManagement['choices'] = [
    {
      key,
      appearance: { title: '安全帽告警', icon: 'safety' },
      counts: [
        { id: 'pending', label: '待处置告警' },
        { id: 'urgent', label: '高优先级告警' },
      ],
      displays: [
        { id: 'alerts', label: '当前告警', mode: 'LIST', fullEntryDeclared: true, fullEntryModuleAlias: key },
        { id: 'restricted', label: '受限入口的告警', mode: 'LIST', fullEntryDeclared: true },
        { id: 'summary', label: '仅显示摘要', mode: 'LIST', fullEntryDeclared: false },
      ],
    },
  ];
  let settings: NotificationSourceManagement = {
    version: -1,
    order: [],
    business: { [key]: { enabled: false, countTarget: 'pending', displayTarget: 'alerts' } },
    choices,
  };
  const reads: string[] = [];
  let count = 2;
  let rowTitle = '东门安全帽未上线';
  async function request<T>({ path: url, method, body }: HttpRequestOptions): Promise<T> {
    if (method === 'PUT') {
      const save = JSON.parse(JSON.stringify(body)) as NotificationSourceSave;
      settings = { ...settings, ...save, version: settings.version + 1 };
      return settings as T;
    }
    if (url === path) return settings as T;
    if (url === path + '/effective') {
      const selected = settings.business[key]!;
      const choice = choices[0]!;
      return {
        ...settings,
        standard: selected.enabled
          ? {
              [key]: {
                appearance: choice.appearance,
                countLabel: choice.counts.find(({ id }) => id === selected.countTarget)?.label,
                fullEntryModuleAlias: choice.displays.find(({ id }) => id === selected.displayTarget)
                  ?.fullEntryModuleAlias,
              },
            }
          : {},
      } as T;
    }
    reads.push(url);
    const selected = settings.business[key]!;
    const prefix = path + '/standard/' + [key, selected.countTarget, selected.displayTarget].join('/');
    if (url === prefix + '/count') return { count: selected.countTarget === 'pending' ? 4 : count } as T;
    if (url === prefix + '/items')
      return [{ key: 'east', title: rowTitle, description: '东门', occurredAt: '2026-11-28T01:40:00Z' }] as T;
    throw new Error(url);
  }
  const settingsVisible = ref(true);
  const menu = {
    id: 'safety-menu',
    schemeId: 'safety',
    title: '安全帽监控',
    moduleAlias: key,
    entryType: 'module',
    openMode: 'tab',
  } satisfies MenuTreeNode['record'];
  const menus: MenuTreeNode[] = [{ record: menu, children: [] }];
  let onChange: NotificationSectionChangeHandler | undefined;
  const openMenu = vi.fn();
  const screen = defineComponent({
    setup() {
      const session = { currentUser: { userId: 'inspector', tenantId: 'plant', system: false } };
      const configuration = provideNotificationSourceConfiguration({
        http: () => ({ request }),
        sections: () => [mail],
        menus: () => menus,
        session: () => session,
        sessionScope: () => undefined,
      });
      return () =>
        h(UiSidePanelHost, { style: 'height: 100vh; overflow: auto' }, () =>
          settingsVisible.value
            ? h(NotificationSourceConfigurationView)
            : h(WorkbenchNotifications, {
                session,
                menus,
                sections: configuration.displayed.value,
                connected: true,
                subscribe(handler) {
                  onChange = handler;
                  return {
                    unsubscribe: () => {
                      onChange = undefined;
                    },
                  };
                },
              }),
        );
    },
  });

  const shell = defineComponent({
    setup() {
      providePlatformTimeZoneContext(ref('Asia/Shanghai'));
      provideWorkbenchNavigation({
        openMenu,
        canOpenMenu: () => true,
        openPage: () => ({ created: false }),
        openRoute: () => ({ created: false }),
        replaceRoute: () => ({ created: false }),
        closeCurrentTab: () => ({ created: false }),
        replacePage: () => undefined,
        closePage: () => undefined,
        setTabName: () => undefined,
      });
      return () => h(screen);
    },
  });

  await page.viewport(1536, 920);
  const wrapper = mount(shell, { attachTo: document.body });
  try {
    const preview = page.getByRole('region', { name: /面板预览/ });
    const enable = page.getByRole('switch', { name: '启用 安全帽告警' });
    const row = page.getByRole('row').filter({ hasText: '安全帽告警' });
    const viewAll = preview.getByRole('button', { name: '查看全部' });
    const save = page.getByRole('button', { name: '保存配置', exact: true });
    const edit = (title: string) => page.getByRole('button', { name: '编辑 ' + title }).click();
    const apply = () => page.getByRole('button', { name: /^应\s*用$/ }).click();
    const missingEntry = page.getByText('此展示方式未声明「查看全部」入口。', { exact: true });
    const unavailableMenu = page.getByText('当前账号或宿主没有可用菜单，无法查看全部。', {
      exact: true,
    });
    const sample = '一项需要关注的业务事项';
    await expect.element(enable).toHaveAttribute('aria-checked', 'false');
    await enable.click();
    await row.getByRole('button', { name: '上移 安全帽告警' }).click();
    await preview.getByRole('button', { name: '安全帽告警' }).click();
    await expect.element(viewAll).toBeVisible();
    await expect.element(preview.getByText(sample)).toBeVisible();
    await expect.element(preview.getByRole('button', { name: sample })).not.toBeInTheDocument();
    await viewAll.click();
    expect(openMenu).not.toHaveBeenCalled();

    await preview.getByRole('button', { name: '站内信' }).click();
    await edit('安全帽告警');
    const icon = page.getByRole('button', { name: /^图标 · / });
    const picker = page.getByRole('group', { name: '图标', exact: true });
    const iconSearch = picker.getByRole('textbox', { name: '搜索图标' });
    const cancel = () => page.getByRole('button', { name: /^取\s*消$/ }).click();
    const mailOption = picker.getByRole('button', { name: '信封', exact: true });
    const defaultIcon = picker.getByRole('button', { name: '使用来源默认图标', exact: true });
    const chooseMailIcon = async () => {
      await icon.click();
      await mailOption.click();
    };
    await expect.element(preview.getByRole('heading', { name: '安全帽告警' })).toBeVisible();
    await expect.element(page.getByText(key, { exact: true })).not.toBeVisible();
    await page.getByText('来源信息', { exact: true }).click();
    await expect.element(page.getByText(key, { exact: true })).toBeVisible();
    await icon.click();
    await expect.element(iconSearch).toHaveFocus();
    await expect.element(defaultIcon).toHaveAttribute('aria-pressed', 'true');
    expect(defaultIcon.element().querySelector('svg.lucide-hard-hat')).not.toBeNull();
    expect(mailOption.element().querySelector('svg[data-icon="mail"]')).not.toBeNull();
    expect(mailOption.element().textContent?.trim()).toBe('');
    await iconSearch.fill('不存在的图标');
    await expect.element(picker.getByRole('status')).toHaveTextContent('没有匹配的图标');
    await expect.element(defaultIcon).toBeVisible();
    await userEvent.keyboard('{Escape}');
    await expect.element(icon).toHaveFocus();
    await expect.element(picker).not.toBeInTheDocument();
    await icon.click();
    await iconSearch.fill('MAIL');
    await expect.element(mailOption).toBeVisible();
    await expect.element(picker.getByRole('button', { name: '公告', exact: true })).not.toBeInTheDocument();
    await userEvent.keyboard('{Tab}');
    await expect.element(mailOption).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    await expect.element(icon).toHaveFocus();
    await expect.element(preview.getByRole('heading', { name: '安全帽告警' })).toBeVisible();
    expect(
      preview.getByRole('button', { name: '安全帽告警' }).element().querySelector('[data-icon="mail"]'),
    ).not.toBeNull();
    await cancel();
    expect(
      preview.getByRole('button', { name: '安全帽告警' }).element().querySelector('[data-icon="mail"]'),
    ).toBeNull();

    await edit('安全帽告警');
    await expect.element(missingEntry).not.toBeInTheDocument();
    await expect.element(unavailableMenu).not.toBeInTheDocument();
    await page.getByRole('textbox', { name: '显示名称' }).fill('现场安全帽告警');
    await page.getByText('待处置告警', { exact: true }).click();
    await page.getByText('高优先级告警', { exact: true }).click();
    await page.getByText('标准列表 · 当前告警', { exact: true }).click();
    await page.getByText('标准列表 · 受限入口的告警', { exact: true }).click();
    await expect.element(unavailableMenu).toBeVisible();
    await expect.element(missingEntry).not.toBeInTheDocument();
    await page.screenshot({ path: '../../test-results/notification-standard-unavailable-menu.png' });
    await page.getByTitle('标准列表 · 受限入口的告警', { exact: true }).first().click();
    await page.getByText('标准列表 · 仅显示摘要', { exact: true }).click();
    await expect.element(missingEntry).toBeVisible();
    await expect.element(unavailableMenu).not.toBeInTheDocument();
    await expect.element(viewAll).not.toBeInTheDocument();
    await expect.element(preview.getByRole('heading', { name: '现场安全帽告警' })).toBeVisible();
    await chooseMailIcon();
    expect(icon.element().querySelector('[data-icon="mail"]')).not.toBeNull();
    await icon.click();
    await expect.element(icon).toHaveAttribute('aria-expanded', 'true');
    await expect.element(mailOption).toHaveAttribute('aria-pressed', 'true');
    expect(
      preview.getByRole('button', { name: '现场安全帽告警' }).element().querySelector('[data-icon="mail"]'),
    ).not.toBeNull();
    await page.screenshot({ path: '../../test-results/notification-source-edit-icons.png' });
    await userEvent.keyboard('{Escape}');
    await page.screenshot({ path: '../../test-results/notification-standard-missing-entry.png' });
    await apply();
    expect(settings.business[key]?.icon).toBeUndefined();
    await expect.element(viewAll).not.toBeInTheDocument();
    await expect.element(preview.getByText(sample)).toBeVisible();
    await expect.element(preview.getByText(/待关注 · 标准列表 · 仅显示摘要/)).toBeVisible();
    await expect.element(preview.getByText('2026-11-28 09:40')).toBeVisible();
    await expect.element(preview.getByRole('button', { name: sample })).not.toBeInTheDocument();
    await expect.element(preview.getByRole('link', { name: sample })).not.toBeInTheDocument();
    await expect
      .element(preview.getByRole('button', { name: '现场安全帽告警' }))
      .toHaveAttribute('aria-description', '高优先级告警 1');
    expect(reads).toEqual([]);
    await page.screenshot({ path: '../../test-results/notification-standard-preview.png' });
    await save.click();
    await expect.element(page.getByText('配置已保存')).toBeVisible();
    expect(settings.order[0]).toBe(key);
    expect(settings.business[key]?.icon).toBe('mail');

    settingsVisible.value = false;
    const dialog = page.getByRole('dialog', { name: '消息通知' });
    await page.getByRole('button', { name: '消息通知，共 2 项' }).click();
    await expect.element(dialog.getByText(rowTitle)).toBeVisible();
    await expect
      .element(dialog.getByText('2026-11-28 09:40'))
      .toHaveAttribute('datetime', '2026-11-28T01:40:00.000Z');
    await expect.element(dialog.getByRole('button', { name: '查看全部' })).not.toBeInTheDocument();
    rowTitle = '东门安全帽已恢复';
    count = 1;
    onChange?.({ sectionKey: key, tenantId: 'plant' });
    await expect.element(dialog.getByText(rowTitle)).toBeVisible();
    await expect.element(page.getByRole('button', { name: '消息通知，共 1 项' })).toBeVisible();
    expect(reads).toContain(path + '/standard/' + key + '/urgent/summary/items');

    settingsVisible.value = true;
    reads.length = 0;
    await edit('现场安全帽告警');
    await page.viewport(390, 890);
    await icon.click();
    await expect.element(picker).toBeVisible();
    const pickerBounds = picker.element().getBoundingClientRect();
    expect(pickerBounds.left).toBeGreaterThanOrEqual(0);
    expect(pickerBounds.right).toBeLessThanOrEqual(390);
    await page.screenshot({ path: '../../test-results/notification-source-edit-icons-mobile.png' });
    await defaultIcon.click();
    expect(icon.element().querySelector('svg.lucide-hard-hat')).not.toBeNull();
    await expect.element(icon).toHaveFocus();
    expect(settings.business[key]?.icon).toBe('mail');
    await page.viewport(1536, 960);
    await page.getByText('高优先级告警', { exact: true }).click();
    await page.getByText('待处置告警', { exact: true }).click();
    await page.getByText('标准列表 · 仅显示摘要', { exact: true }).click();
    await page.getByText('标准列表 · 当前告警', { exact: true }).click();
    await expect.element(missingEntry).not.toBeInTheDocument();
    await expect.element(unavailableMenu).not.toBeInTheDocument();
    await apply();
    await preview.getByRole('button', { name: '现场安全帽告警' }).click();
    await expect.element(viewAll).toBeVisible();
    expect(reads).toEqual([]);
    await save.click();
    await expect.element(page.getByText('配置已保存')).toBeVisible();
    expect(settings.business[key]?.icon).toBeNull();
    settingsVisible.value = false;
    await page.getByRole('button', { name: '消息通知，共 4 项' }).click();
    await expect.element(dialog.getByText(rowTitle)).toBeVisible();
    await page.screenshot({ path: '../../test-results/notification-standard-runtime.png' });
    await dialog.getByRole('button', { name: '查看全部' }).click();
    expect(openMenu).toHaveBeenCalledExactlyOnceWith(menu);
    await expect.element(dialog).not.toBeInTheDocument();
  } finally {
    wrapper.unmount();
  }
});
