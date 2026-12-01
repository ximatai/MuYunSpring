import { readFileSync } from 'node:fs';
import * as Vue from 'vue';
import { flushPromises, mount } from '@vue/test-utils';
import { expect, it, vi } from 'vitest';
import type * as Consumer from '../../../src/consumer';
import type { safetyAlertNotificationSection } from '../../../examples/business-web/src/safetyAlertNotificationSection';

type Sdk = Pick<
  typeof Consumer,
  | 'AppWorkbenchShell'
  | 'createWorkflowTodoNotificationSection'
  | 'createBusinessNotificationSession'
  | 'UiLanguageProvider'
  | 'createLanguageContext'
> & { safetyAlertNotificationSection: typeof safetyAlertNotificationSection };

it('an independently installed app can register a platform section and its own Vue panel', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk: Sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const language = sdk.createLanguageContext();
  language.registerResources('zh-CN', {
    'business.example.safety-alerts': '安全帽告警',
    'business.example.safety-alerts-count': '待关注告警',
    'business.example.safety-alert-helmet': '东门设备检测到安全帽离线',
  });
  const request = vi.fn(async () => ({ items: [{ code: 'ALL', count: 2 }] }));
  const sections = [
    sdk.safetyAlertNotificationSection,
    sdk.createWorkflowTodoNotificationSection({ request: request as Consumer.HttpClient['request'] }),
  ];
  const menus = ['business.safety_alert', 'iam.workflow_workbench'].map((moduleAlias) => ({
    record: { id: moduleAlias, moduleAlias, title: moduleAlias, schemeId: 'example' },
    children: [],
  }));

  const notificationScopeKey = Vue.ref(1);
  const startup: Consumer.WorkbenchStartupState = {
    session: { currentUser: { userId: 'example', system: false, tenantId: 'example-tenant' } },
    menus,
  };
  const root = document.body.appendChild(document.createElement('div'));
  const wrapper = mount(sdk.UiLanguageProvider, {
    attachTo: root,
    props: { context: language },
    slots: {
      default: () =>
        Vue.h(sdk.AppWorkbenchShell, {
          location: '/',
          startup,
          notificationSections: sections,
          notificationScopeKey: notificationScopeKey.value,
        }),
    },
  });

  try {
    await flushPromises();
    expect(request).toHaveBeenCalledOnce();
    await wrapper.get('button[aria-label="消息通知，共 3 项"]').trigger('click');
    await vi.waitFor(() =>
      expect(document.querySelector('[role="dialog"][aria-label="消息通知"]')?.textContent).toContain(
        '东门设备检测到安全帽离线',
      ),
    );
    expect(request).toHaveBeenCalledOnce();

    notificationScopeKey.value++;
    await flushPromises();
    expect(request).toHaveBeenCalledTimes(2);
    expect(wrapper.get('button[aria-label="消息通知，共 3 项"]').attributes('aria-expanded')).toBe('false');
    expect(document.querySelector('[role="dialog"][aria-label="消息通知"]')).toBeNull();
  } finally {
    wrapper.unmount();
    root.remove();
  }
});

it('an independently installed host can shelve and remove a no-action reminder for the session', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk: Sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const language = sdk.createLanguageContext();
  const executeAction = vi.fn(async () => true);
  const notice: Consumer.WebBusinessNotification = {
    id: 'host-1',
    code: 'business.safety',
    title: '东门监测提醒',
    content: '请查看监测系统',
    dismissible: true,
    actions: [],
  };
  const notifications = Vue.shallowRef<Consumer.WebBusinessNotification[]>([]);
  const liveNotifications = Vue.shallowRef<Consumer.WebBusinessNotification[]>([]);
  const receipt = '2026-11-30T04:15:00.000Z';
  const session = sdk.createBusinessNotificationSession({
    isCurrent: () => true,
    now: () => Date.parse(receipt),
    onChange: (all, live) => {
      notifications.value = all;
      liveNotifications.value = live;
    },
  });
  session.register({ id: 'monitor', owns: (item) => item.code === notice.code, load: async () => [notice] });
  const dismiss = vi.fn((id: string) => session.dismiss(id));
  const startup: Consumer.WorkbenchStartupState = {
    session: {
      currentUser: { userId: 'reader', system: false, tenantId: 'example-tenant', timeZone: 'Asia/Shanghai' },
    },
    menus: [],
  };
  const root = document.body.appendChild(document.createElement('div'));
  const wrapper = mount(sdk.UiLanguageProvider, {
    attachTo: root,
    props: { context: language },
    slots: {
      default: () =>
        Vue.h(sdk.AppWorkbenchShell, {
          location: '/',
          startup,
          businessNotifications: {
            notifications: notifications.value,
            liveNotifications: liveNotifications.value,
            executeAction,
            dismiss,
          },
        }),
    },
  });
  const bell = () => wrapper.find('.notification-trigger-button');
  const panel = () => document.querySelector('[role="dialog"][aria-label="消息通知"]');
  try {
    expect(bell().exists()).toBe(false);
    session.receive(notice);
    await flushPromises();
    const floatingTime = wrapper.get('.business-notification-card time');
    expect(floatingTime.attributes('datetime')).toBe(receipt);
    expect(floatingTime.text()).toBe('2026-11-30 12:15:00');
    await wrapper.get('button[aria-label="收起提醒"]').trigger('click');
    expect(wrapper.find('.business-notification-card').exists()).toBe(false);
    expect(dismiss).not.toHaveBeenCalled();
    expect(bell().attributes('aria-label')).toBe('消息通知，共 1 项');
    await bell().trigger('click');
    await vi.waitFor(() => expect(panel()?.textContent).toContain(notice.title));
    const listTime = panel()?.querySelector('time');
    expect(listTime?.dateTime).toBe(receipt);
    expect(listTime?.textContent?.trim()).toBe('2026-11-30 12:15:00');
    expect(listTime?.title).toContain('接收时间');

    const remove = panel()?.querySelector<HTMLButtonElement>('button[aria-label="移除提醒：东门监测提醒"]');
    expect(remove).not.toBeNull();
    remove?.click();
    await vi.waitFor(() => expect(bell().exists()).toBe(false));
    expect(panel()).toBeNull();
    expect(dismiss).toHaveBeenCalledExactlyOnceWith(notice.id);
    expect(executeAction).not.toHaveBeenCalled();

    session.receive(notice);
    await session.recover();
    await flushPromises();
    expect(bell().exists()).toBe(false);
    expect(wrapper.find('.business-notification-card').exists()).toBe(false);

    const action = {
      kind: 'navigate',
      key: 'open',
      label: '查看监测',
      moduleAlias: 'business.safety_alert',
      dismissOnSuccess: false,
    } as const;
    const actionable = { ...notice, id: 'host-2', actions: [action] };
    session.receive(actionable);
    await flushPromises();
    await wrapper.get('button[aria-label="收起提醒"]').trigger('click');
    await bell().trigger('click');
    await vi.waitFor(() => expect(panel()?.textContent).toContain(action.label));
    const open = [...(panel()?.querySelectorAll('button') ?? [])].find(
      (button) => button.textContent === action.label,
    );
    open?.click();
    await vi.waitFor(() =>
      expect(executeAction).toHaveBeenCalledExactlyOnceWith({ ...actionable, receivedAt: receipt }, action),
    );
  } finally {
    session.dispose();
    wrapper.unmount();
    root.remove();
  }
});

it('keeps a replacement reminder actionable in an independently installed host', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk: Sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const action = {
    kind: 'record',
    key: 'process',
    label: 'Review',
    moduleAlias: 'business.safety_alert',
    recordId: 'monitor',
    actionCode: 'review',
    arguments: { version: 1 },
    dismissOnSuccess: true,
  } as const;
  const notification: Consumer.WebBusinessNotification = {
    id: 'monitor',
    code: 'business.safety',
    title: 'First revision',
    content: 'Review the monitor report',
    dismissible: true,
    actions: [action],
  };
  const replacement = {
    ...notification,
    title: 'Second revision',
    actions: [{ ...action, arguments: { version: 2 }, dismissOnSuccess: false }],
  };
  const notices = Vue.shallowRef([notification]);
  let resolveFirst: (result: boolean) => void = () => {};
  const executeAction = vi
    .fn()
    .mockImplementationOnce(
      () =>
        new Promise<boolean>((resolve) => {
          resolveFirst = resolve;
        }),
    )
    .mockResolvedValueOnce(true);
  const dismiss = vi.fn();
  const startup: Consumer.WorkbenchStartupState = {
    session: { currentUser: { userId: 'reader', system: false, tenantId: 'site' } },
    menus: [],
  };
  const root = document.body.appendChild(document.createElement('div'));
  const wrapper = mount(sdk.UiLanguageProvider, {
    attachTo: root,
    props: { context: sdk.createLanguageContext() },
    slots: {
      default: () =>
        Vue.h(sdk.AppWorkbenchShell, {
          location: '/',
          startup,
          businessNotifications: {
            notifications: notices.value,
            liveNotifications: [],
            executeAction,
            dismiss,
          },
        }),
    },
  });
  const review = () =>
    [...document.querySelectorAll<HTMLButtonElement>('[role="dialog"] button')].find(
      (button) => button.textContent?.trim() === 'Review',
    );
  try {
    await wrapper.get('.notification-trigger-button').trigger('click');
    await vi.waitFor(() => expect(review()).toBeDefined());
    review()?.click();
    await flushPromises();
    expect(review()?.disabled).toBe(true);
    notices.value = [replacement];
    await vi.waitFor(() => expect(document.body.textContent).toContain(replacement.title));
    resolveFirst(true);
    await flushPromises();
    expect(dismiss).not.toHaveBeenCalled();
    expect(review()?.disabled).toBe(false);
    review()?.click();
    await flushPromises();
    expect(executeAction).toHaveBeenNthCalledWith(2, replacement, replacement.actions[0]);
    expect(review()?.disabled).toBe(true);
  } finally {
    wrapper.unmount();
    root.remove();
  }
});

it('renders a backend-declared section from the host HTTP client and keeps one section per key', async () => {
  const bundle = process.env.MUYUN_CONSUMER_CONTRACT_BUNDLE;
  if (!bundle) throw new Error('Run through npm run verify:consumer.');
  const sdk: Sdk = new Function('Vue', `${readFileSync(bundle, 'utf8')}\nreturn MuyunConsumerContract;`)(Vue);
  const language = sdk.createLanguageContext();
  language.registerResources('zh-CN', {
    'business.example.safety-alerts': '安全帽告警',
    'business.example.safety-alerts-count': '待关注告警',
  });
  const configuredKey = 'business.inspection_due';
  const installedKey = sdk.safetyAlertNotificationSection.key;
  const selected = { enabled: true, countTarget: 'pending', displayTarget: 'list' };
  const descriptor = { appearance: { title: '巡检到期', icon: 'safety' }, countLabel: '待巡检' };
  const configPath = '/platform.notification_source_configuration';
  const read = vi.fn(async (path: string) => {
    if (path === configPath + '/effective')
      return {
        order: [configuredKey, installedKey],
        business: { [configuredKey]: selected, [installedKey]: selected },
        standard: {
          [configuredKey]: descriptor,
          [installedKey]: { ...descriptor, appearance: { ...descriptor.appearance, title: '重复板块' } },
        },
      };
    const target = configPath + '/standard/' + configuredKey + '/pending/list';
    if (path === target + '/count') return { count: 3 };
    if (path === target + '/items') return [{ key: 'east', title: '东门巡检到期' }];
    throw new Error(path);
  });
  const http: Consumer.HttpClient = {
    request: async <T>({ path }: Parameters<Consumer.HttpClient['request']>[0]) => (await read(path)) as T,
  };
  const startup: Consumer.WorkbenchStartupState = {
    session: { currentUser: { userId: 'example', system: false, tenantId: 'example-tenant' } },
    menus: [
      {
        record: { id: 'alerts', moduleAlias: installedKey, title: '安全帽监控', schemeId: 'example' },
        children: [],
      },
    ],
  };
  const root = document.body.appendChild(document.createElement('div'));
  const wrapper = mount(sdk.UiLanguageProvider, {
    attachTo: root,
    props: { context: language },
    slots: {
      default: () =>
        Vue.h(sdk.AppWorkbenchShell, {
          location: '/',
          startup,
          notificationConfigurationHttp: http,
          notificationSections: [sdk.safetyAlertNotificationSection],
        }),
    },
  });
  try {
    await flushPromises();
    await wrapper.get('button[aria-label="消息通知，共 4 项"]').trigger('click');
    const panel = () => document.querySelector('[role="dialog"][aria-label="消息通知"]');
    await vi.waitFor(() => expect(panel()?.textContent).toContain('东门巡检到期'));
    expect(panel()?.querySelectorAll('button[aria-label="巡检到期"]')).toHaveLength(1);
    expect(panel()?.querySelectorAll('button[aria-label="安全帽告警"]')).toHaveLength(1);
    expect(panel()?.querySelector('button[aria-label="重复板块"]')).toBeNull();
    expect(read.mock.calls.every(([path]) => !path.includes('/standard/' + installedKey))).toBe(true);
  } finally {
    wrapper.unmount();
    root.remove();
  }
});
