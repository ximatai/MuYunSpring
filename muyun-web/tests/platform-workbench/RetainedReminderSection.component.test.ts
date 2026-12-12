import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import {
  AppError,
  type HttpClient,
  type HttpRequestOptions,
  type NotificationSectionChangeHandler,
  type RealtimeSubscription,
} from '@muyun/web-core';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import { createRetainedReminderSection } from '@/platform-workbench/retainedReminderSection';
import type { RetainedReminder } from '@/platform-workbench/retainedReminderClient';
import type { PageDescriptorResolveOptions } from '@/platform-workbench/menuNavigation';
import {
  provideWorkbenchNavigation,
  type WorkbenchNavigation,
} from '@/platform-workbench/workbenchNavigation';

const context = {
  currentUser: { userId: 'recipient', tenantId: 'helmet-site', system: false },
};

const reminder: RetainedReminder = {
  id: 'reminder-1',
  revision: 1,
  title: '安全帽 7',
  content: '监测值 10',
  active: true,
  updatedAt: '2026-11-30T08:00:00Z',
  acknowledgementPending: true,
};

const dialog = () => document.querySelector<HTMLElement>('.workbench-notifications[role="dialog"]');

function button(label: string) {
  const element = [...(dialog()?.querySelectorAll('button') ?? [])].find(
    (candidate) => candidate.textContent?.trim() === label,
  );
  expect(element).toBeDefined();
  return element!;
}

function fixture(
  transport: (request: HttpRequestOptions) => unknown,
  resolveOptions?: PageDescriptorResolveOptions,
) {
  const request = vi.fn(async (options: HttpRequestOptions) => transport(options));
  const http: HttpClient = { request: <T>(options: HttpRequestOptions) => request(options) as Promise<T> };
  const subscribe = vi.fn<(handler: NotificationSectionChangeHandler) => RealtimeSubscription>(() => ({
    unsubscribe: vi.fn(),
  }));
  const openPage = vi.fn<WorkbenchNavigation['openPage']>(() => ({ created: true }));
  const sections = [createRetainedReminderSection(http, resolveOptions)];
  const wrapper = mount(
    defineComponent({
      setup() {
        const ignored = () => ({ created: false });
        provideWorkbenchNavigation({
          openPage,
          openRoute: ignored,
          replaceRoute: ignored,
          closeCurrentTab: ignored,
          replacePage: vi.fn(),
          closePage: vi.fn(),
          setTabName: vi.fn(),
        });
        return () =>
          h(WorkbenchNotifications, { session: context, menus: [], connected: true, sections, subscribe });
      },
    }),
    { attachTo: document.body.appendChild(document.createElement('div')) },
  );
  return { wrapper, request, subscribe, openPage };
}

afterEach(() => document.body.replaceChildren());

it('keeps reading distinct from acknowledgement and refreshes the authoritative count after actions and pushes', async () => {
  let item = reminder;
  const { wrapper, request, subscribe } = fixture(({ path, body }) => {
    if (path.endsWith('/count')) {
      return { count: item.active && (!item.readAt || item.acknowledgementPending) ? 1 : 0 };
    }
    if (path.endsWith('/inbox')) return { items: [item], hasMore: false };
    expect(body).toEqual({ revision: item.revision });
    if (path.endsWith('/read')) item = { ...item, readAt: item.updatedAt };
    else if (path.endsWith('/acknowledge')) {
      item = { ...item, acknowledgementPending: false, acknowledgedAt: item.updatedAt };
    } else throw new Error(`Unexpected request: ${path}`);
  });
  await flushPromises();
  expect(request.mock.calls.map(([call]) => call.path)).toEqual(['/platform.retained_reminder/count']);
  await wrapper.get('button[aria-label="消息通知，共 1 项"]').trigger('click');
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('监测值 10'));
  expect(dialog()?.textContent).toContain('未读');
  expect(dialog()?.textContent).not.toContain('打开来源记录');
  expect(request.mock.calls.filter(([call]) => call.method === 'POST')).toHaveLength(0);

  button('标为已读').click();
  await vi.waitFor(() => expect(dialog()?.textContent).not.toContain('未读'));
  expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(true);
  expect(dialog()?.textContent).toContain('待知悉');

  button('确认知悉').click();
  await vi.waitFor(() => {
    expect(wrapper.find('button[aria-label="消息通知"]').exists()).toBe(true);
    expect(dialog()?.textContent).toContain('已知悉');
  });
  expect(request.mock.calls.filter(([call]) => call.method === 'POST').map(([call]) => call.path)).toEqual([
    '/platform.retained_reminder/reminder-1/read',
    '/platform.retained_reminder/reminder-1/acknowledge',
  ]);

  item = { ...item, revision: 2, content: '监测值已恢复', active: false };
  subscribe.mock.calls[0]![0]({
    tenantId: context.currentUser.tenantId,
    sectionKey: 'platform.retained_reminder.pending',
  });
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('监测值已恢复'));
  expect(dialog()?.textContent).toContain('已解除');
  wrapper.unmount();
});

it('reloads a changed revision before allowing another acknowledgement attempt', async () => {
  let item = reminder;
  const { wrapper, request } = fixture(({ path, method }) => {
    if (path.endsWith('/count')) return { count: 1 };
    if (path.endsWith('/inbox')) return { items: [item], hasMore: false };
    if (method === 'POST') {
      item = { ...item, revision: 2, content: '监测值 35' };
      throw new AppError('revision changed', { status: 409 });
    }
    throw new Error(`Unexpected request: ${path}`);
  });
  await flushPromises();
  await wrapper.get('button[aria-label="消息通知，共 1 项"]').trigger('click');
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('监测值 10'));
  button('确认知悉').click();
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('监测值 35'));
  expect(dialog()?.textContent).toContain('提醒状态未更新');
  expect(request.mock.calls.filter(([call]) => call.method === 'POST')).toHaveLength(1);
  wrapper.unmount();
});

it.each([
  {
    resolveOptions: undefined,
    page: {
      pageType: 'dynamic-module',
      target: { moduleAlias: 'monitoring.alert', pageMode: 'DETAIL' },
    },
  },
  {
    resolveOptions: { businessModuleRoutes: { 'monitoring.alert': '/monitoring/handling' } },
    page: {
      pageType: 'business-route',
      target: { moduleAlias: 'monitoring.alert', route: '/monitoring/handling' },
    },
  },
])(
  'opens the source via the current host without responding to the reminder',
  async ({ resolveOptions, page }) => {
    const item = { ...reminder, target: { moduleAlias: 'monitoring.alert', recordId: 'source-42' } };
    const { wrapper, request, openPage } = fixture(({ path }) => {
      if (path.endsWith('/count')) return { count: 1 };
      if (path.endsWith('/inbox')) return { items: [item], hasMore: false };
      throw new Error(`Unexpected request: ${path}`);
    }, resolveOptions);

    await flushPromises();
    await wrapper.get('button[aria-label="消息通知，共 1 项"]').trigger('click');
    await vi.waitFor(() => expect(dialog()?.textContent).toContain('打开来源记录'));
    expect(dialog()?.textContent).toContain('未读');
    expect(dialog()?.textContent).toContain('待知悉');
    // Opening the panel schedules a count refresh independently of its lazy inbox component.
    await vi.waitFor(() =>
      expect(request.mock.calls.filter(([call]) => call.path.endsWith('/count'))).toHaveLength(2),
    );
    expect(request.mock.calls.map(([call]) => call.path).sort()).toEqual([
      '/platform.retained_reminder/count',
      '/platform.retained_reminder/count',
      '/platform.retained_reminder/inbox',
    ]);
    button('打开来源记录').click();
    expect(openPage).toHaveBeenCalledExactlyOnceWith(
      expect.objectContaining({
        ...page,
        target: expect.objectContaining(page.target),
        params: { recordId: 'source-42' },
        tabPolicy: { identity: 'by-params', closable: true, cacheable: true },
      }),
    );
    await vi.waitFor(() => expect(dialog()).toBeNull());
    expect(request).toHaveBeenCalledTimes(3);
    wrapper.unmount();
  },
);
