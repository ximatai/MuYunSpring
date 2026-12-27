import { flushPromises, mount } from '@vue/test-utils';
import { h, type FunctionalComponent } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import { AppError, type NotificationSectionChangeHandler } from '@muyun/web-core';
import type { CurrentUser } from '@muyun/web-contracts';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import type {
  NotificationSection,
  NotificationSectionCount,
  NotificationSectionItem,
  NotificationSectionPanelProps,
  NotificationSectionRequest,
} from '@/platform-workbench/notificationSections';

const user: CurrentUser = { userId: 'user-a', tenantId: 'tenant-a', system: false };
const countLabel = () => '待处理';
function listSection(key: string, title: string, count: number) {
  return {
    key,
    title,
    countLabel,
    iconName: 'check' as const,
    loadCount: vi.fn<(request: NotificationSectionRequest) => Promise<number>>(async () => count),
    loadItems: vi.fn<(request: NotificationSectionRequest) => Promise<NotificationSectionItem[]>>(
      async () => [{ key, title: `事项 ${title}` }],
    ),
  };
}
function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((complete) => {
    resolve = complete;
  });
  return { promise, resolve };
}
function subscriptions() {
  const handlers: NotificationSectionChangeHandler[] = [];
  const unsubscribe = vi.fn();
  const subscribe = vi.fn((handler: NotificationSectionChangeHandler) => {
    handlers.push(handler);
    return { unsubscribe };
  });
  return { handlers, subscribe, unsubscribe };
}

function dialog() {
  return document.querySelector<HTMLElement>('.workbench-notifications[role="dialog"]');
}

async function selectSection(title: string) {
  const button = [...dialog()!.querySelectorAll('button[aria-pressed]')].find(
    (element) => element.getAttribute('aria-label') === title,
  ) as HTMLButtonElement;
  button.click();
  await flushPromises();
}

const attached = () => document.body.appendChild(document.createElement('div'));
afterEach(() => {
  document.body.replaceChildren();
});

it('adds 2 + 3 + 1 and only mounts the selected content, including a host-owned panel', async () => {
  const notices = listSection('notices', '公告待签', 2);
  const workflow = listSection('workflow', '流程待办', 3);
  const renderHostPanel = vi.fn(() => h('p', '宿主安全帽告警'));
  const hostPanel: FunctionalComponent<NotificationSectionPanelProps> = renderHostPanel;
  const host: NotificationSection = {
    key: 'host',
    title: '安全帽告警',
    iconName: 'notification',
    countLabel,
    loadCount: vi.fn(async () => 1),
    component: hostPanel,
  };
  const forbidden = { ...listSection('forbidden', '无权查看', 100), isVisible: () => false };

  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: {
      session: { currentUser: user },
      menus: [],
      connected: false,
      sections: [notices, workflow, host, forbidden],
    },
  });
  await flushPromises();

  const bell = wrapper.get('button[aria-label="消息通知，共 6 项"]');
  expect(wrapper.text()).toContain('6');
  expect(notices.loadItems).not.toHaveBeenCalled();
  expect(workflow.loadItems).not.toHaveBeenCalled();
  expect(renderHostPanel).not.toHaveBeenCalled();
  expect(forbidden.loadCount).not.toHaveBeenCalled();

  await bell.trigger('click');
  await vi.waitFor(() => expect(dialog()).not.toBeNull());
  await flushPromises();
  expect(
    [...dialog()!.querySelectorAll('button[aria-pressed]')].map((button) => [
      button.getAttribute('aria-label'),
      button.textContent?.trim(),
    ]),
  ).toEqual([
    ['公告待签', '2'],
    ['流程待办', '3'],
    ['安全帽告警', '1'],
  ]);
  expect(dialog()?.querySelector('h2')?.textContent).toBe('公告待签');
  expect(dialog()?.textContent).toContain('事项 公告待签');
  expect(workflow.loadItems).not.toHaveBeenCalled();

  await selectSection('安全帽告警');
  expect(dialog()?.querySelector('h2')?.textContent).toBe('安全帽告警');
  expect(renderHostPanel).toHaveBeenCalledOnce();
  expect(dialog()?.textContent).toContain('宿主安全帽告警');
  await selectSection('流程待办');
  expect(workflow.loadItems).toHaveBeenCalledOnce();
  expect(dialog()?.textContent).toContain('事项 流程待办');
  expect(dialog()?.textContent).not.toContain('宿主安全帽告警');
});

it('coalesces repeated pushes, refreshes only the affected source, and recalibrates all on reconnect', async () => {
  const workflow = listSection('workflow', '流程待办', 2);
  const host = listSection('host', '告警', 3);
  const { handlers, subscribe } = subscriptions();
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: {
      session: { currentUser: user },
      menus: [],
      sections: [workflow, host],
      connected: true,
      subscribe,
    },
  });
  await flushPromises();
  await wrapper.get('button[aria-label="消息通知，共 5 项"]').trigger('click');
  await flushPromises();

  workflow.loadCount.mockResolvedValue(4);
  workflow.loadItems.mockResolvedValue([{ key: 'new', title: '最新待办' }]);
  const push = handlers[0]!;
  push({ tenantId: 'tenant-a', sectionKey: 'workflow' });
  push({ tenantId: 'tenant-a', sectionKey: 'workflow' });
  push({ tenantId: 'tenant-other', sectionKey: 'host' });
  await vi.waitFor(() => {
    expect(wrapper.find('button[aria-label="消息通知，共 7 项"]').exists()).toBe(true);
    expect(dialog()?.textContent).toContain('最新待办');
  });
  expect(workflow.loadCount).toHaveBeenCalledTimes(2);
  expect(workflow.loadItems).toHaveBeenCalledTimes(2);
  expect(host.loadCount).toHaveBeenCalledOnce();

  workflow.loadCount.mockResolvedValue(1);
  host.loadCount.mockResolvedValue(0);
  await wrapper.setProps({ connected: false });
  await wrapper.setProps({ connected: true });
  await vi.waitFor(() => {
    expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(true);
  });
  expect(workflow.loadCount).toHaveBeenCalledTimes(3);
  expect(host.loadCount).toHaveBeenCalledTimes(2);
  expect(host.loadItems).not.toHaveBeenCalled();
});

it('refreshes selected content during a pending count and does one follow-up count query', async () => {
  const requestedCount = deferred<number>();
  const workflow = listSection('workflow', '流程待办', 3);
  workflow.loadCount.mockReturnValueOnce(requestedCount.promise);
  const { handlers, subscribe } = subscriptions();
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: { session: { currentUser: user }, menus: [], sections: [workflow], connected: true, subscribe },
  });
  await wrapper.get('button[aria-label="消息通知"]').trigger('click');
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('事项 流程待办'));
  workflow.loadItems.mockResolvedValue([{ key: 'new', title: '已刷新待办' }]);

  const push = handlers[0]!;
  push({ tenantId: 'tenant-a', sectionKey: 'workflow' });
  push({ tenantId: 'tenant-a', sectionKey: 'workflow' });
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('已刷新待办'));
  expect(workflow.loadCount).toHaveBeenCalledOnce();

  requestedCount.resolve(1);
  await vi.waitFor(() => expect(wrapper.find('button[aria-label="消息通知，共 3 项"]').exists()).toBe(true));
  expect(workflow.loadCount).toHaveBeenCalledTimes(2);
  expect(workflow.loadItems).toHaveBeenCalledTimes(2);
});

it('drops prior counts, list content, and stale callbacks across tenant and same-tenant user changes', async () => {
  const previousCount = deferred<number>();
  const previousItems = deferred<{ key: string; title: string }[]>();
  const workflow = listSection('workflow', '流程待办', 1);
  workflow.loadCount.mockReturnValueOnce(previousCount.promise);
  workflow.loadItems.mockReturnValueOnce(previousItems.promise);
  const { handlers, subscribe, unsubscribe } = subscriptions();
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: { session: { currentUser: user }, menus: [], sections: [workflow], connected: true, subscribe },
  });
  await wrapper.get('button[aria-label="消息通知"]').trigger('click');
  await vi.waitFor(() => expect(dialog()).not.toBeNull());

  await wrapper.setProps({ session: { currentUser: { ...user, tenantId: 'tenant-b' } } });
  await flushPromises();
  expect(wrapper.get('button[aria-label="消息通知，共 1 项"]').attributes('aria-expanded')).toBe('false');
  expect(workflow.loadCount.mock.calls[0]![0].signal.aborted).toBe(true);
  expect(workflow.loadItems.mock.calls[0]![0].signal.aborted).toBe(true);
  previousCount.resolve(100);
  previousItems.resolve([{ key: 'old', title: '旧租户内容' }]);
  handlers[0]!({ tenantId: 'tenant-b', sectionKey: 'workflow' });
  await flushPromises();
  expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(true);
  expect(document.body.textContent).not.toContain('旧租户内容');
  expect(unsubscribe).toHaveBeenCalledOnce();

  await wrapper.setProps({ session: { currentUser: { ...user, userId: 'user-b', tenantId: 'tenant-b' } } });
  handlers[1]!({ tenantId: 'tenant-b', sectionKey: 'workflow' });
  handlers[2]!({ tenantId: 'tenant-a', sectionKey: 'workflow' });
  await new Promise((resolve) => setTimeout(resolve, 100));
  expect(workflow.loadCount).toHaveBeenCalledTimes(3);
  expect(unsubscribe).toHaveBeenCalledTimes(2);

  await wrapper.setProps({ session: undefined });
  expect(wrapper.find('button').exists()).toBe(false);
  expect(unsubscribe).toHaveBeenCalledTimes(3);
});

it.each(['session replacement', 'host scope change'])(
  'drops prior results and unsubscribes after same-user reauthentication through %s',
  async (change) => {
    const oldCount = deferred<number>();
    const oldContent = deferred<NotificationSectionItem[]>();
    const workflow = listSection('workflow', '流程待办', 2);
    workflow.loadCount.mockReturnValueOnce(oldCount.promise);
    workflow.loadItems.mockReturnValueOnce(oldContent.promise);
    const { subscribe, unsubscribe, handlers } = subscriptions();
    const session = { currentUser: user };
    const wrapper = mount(WorkbenchNotifications, {
      attachTo: attached(),
      props: { session, scopeKey: 1, menus: [], sections: [workflow], connected: true, subscribe },
    });
    await wrapper.get('button[aria-label="消息通知"]').trigger('click');
    await vi.waitFor(() => expect(workflow.loadItems).toHaveBeenCalledOnce());

    await wrapper.setProps(
      change === 'session replacement' ? { session: { currentUser: user } } : { scopeKey: 2 },
    );
    await flushPromises();
    expect(unsubscribe).toHaveBeenCalledOnce();
    expect(subscribe).toHaveBeenCalledTimes(2);
    expect(workflow.loadCount.mock.calls[0]![0].signal.aborted).toBe(true);
    expect(workflow.loadItems.mock.calls[0]![0].signal.aborted).toBe(true);

    // The stale push must not schedule a count. Reopening legitimately schedules its own calibration.
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      oldCount.resolve(100);
      oldContent.resolve([{ key: 'old', title: '上次会话的内容' }]);
      handlers[0]!({ tenantId: 'tenant-a', sectionKey: 'workflow' });
      await vi.advanceTimersByTimeAsync(100);
      await flushPromises();
      const bell = wrapper.get('button[aria-label="消息通知，共 2 项"]');
      expect(bell.attributes('aria-expanded')).toBe('false');
      expect(workflow.loadCount).toHaveBeenCalledTimes(2);
    } finally {
      vi.useRealTimers();
    }
    await wrapper.get('button[aria-label="消息通知，共 2 项"]').trigger('click');
    await vi.waitFor(() => expect(dialog()?.textContent).toContain('事项 流程待办'));
    expect(document.body.textContent).not.toContain('上次会话的内容');
    await vi.waitFor(() => expect(workflow.loadCount).toHaveBeenCalledTimes(3));
  },
);

it.each([401, 403])(
  'clears a count and open content after an authorization response with %s',
  async (status) => {
    const workflow = listSection('workflow', '流程待办', 2);
    const { handlers, subscribe } = subscriptions();
    const wrapper = mount(WorkbenchNotifications, {
      attachTo: attached(),
      props: { session: { currentUser: user }, menus: [], sections: [workflow], connected: true, subscribe },
    });
    await flushPromises();
    await wrapper.get('button[aria-label="消息通知，共 2 项"]').trigger('click');
    await vi.waitFor(() => expect(dialog()?.textContent).toContain('事项 流程待办'));

    workflow.loadCount.mockRejectedValueOnce(new AppError('access lost', { status }));
    handlers[0]!({ tenantId: 'tenant-a', sectionKey: 'workflow' });
    await vi.waitFor(() => expect(dialog()?.textContent).toContain('数量暂不可用'));
    expect(dialog()?.textContent).not.toContain('事项 流程待办');
    expect(wrapper.find('button[aria-label="消息通知，部分数量暂不可用"]').exists()).toBe(true);
  },
);

it('isolates failed counts and content, retries, and hides a zero aggregate', async () => {
  const failed = listSection('failed', '失效板块', 0);
  failed.loadCount.mockRejectedValue(new Error('count failed'));
  failed.loadItems.mockRejectedValue(new Error('content failed'));
  const healthy = listSection('healthy', '可用板块', 3);
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: { session: { currentUser: user }, menus: [], sections: [failed, healthy], connected: false },
  });
  await flushPromises();
  const bell = wrapper.get('button[aria-label="消息通知，共 3 项，部分数量暂不可用"]');
  await bell.trigger('click');
  await vi.waitFor(() => {
    expect(failed.loadCount).toHaveBeenCalledTimes(2);
    expect(dialog()?.textContent).toContain('暂时无法加载板块内容');
  });
  expect(dialog()?.textContent).toContain('数量暂不可用');

  await selectSection('可用板块');
  expect(dialog()?.textContent).toContain('事项 可用板块');

  failed.loadItems.mockResolvedValue([{ key: 'recovered', title: '恢复后的板块内容' }]);
  await selectSection('失效板块');
  await vi.waitFor(() => {
    expect(failed.loadCount).toHaveBeenCalledTimes(3);
    expect(dialog()?.textContent).toContain('恢复后的板块内容');
  });
  expect(dialog()?.textContent).toContain('数量暂不可用');
  expect(bell.attributes('aria-label')).toBe('消息通知，共 3 项，部分数量暂不可用');

  const retry = [...dialog()!.querySelectorAll('button')].find(
    (element) => element.textContent?.replace(/\s/g, '') === '重试',
  )!;
  failed.loadCount.mockResolvedValue(0);
  retry.click();
  await vi.waitFor(() => {
    expect(failed.loadCount).toHaveBeenCalledTimes(4);
    expect(dialog()?.textContent).not.toContain('数量暂不可用');
    expect(bell.attributes('aria-label')).toBe('消息通知，共 3 项');
  });

  healthy.loadCount.mockResolvedValue(0);
  await wrapper.setProps({ connected: true });
  await vi.waitFor(() => {
    expect(bell.attributes('aria-label')).toBe('消息通知');
  });
});

it.each([
  { entry: 'pending', onOpen: 1 },
  { entry: 'completed', onOpen: 2 },
])(
  'recreates a host panel after a component error and scopes its invalidation to its current identity ($entry entry refresh)',
  async ({ entry, onOpen }) => {
    let failed = true;
    let invalidate: NotificationSectionPanelProps['invalidate'] | undefined;
    const hostPanel: FunctionalComponent<NotificationSectionPanelProps> = (props) => {
      if (failed) throw new Error('host component fault');
      invalidate = props.invalidate;
      return h('p', `宿主版本 ${props.refreshRevision}`);
    };
    hostPanel.props = ['context', 'refreshRevision', 'invalidate'];
    const host = {
      ...listSection('host', '自定义板块', 1),
      loadItems: undefined,
      component: hostPanel,
    } satisfies NotificationSection;
    const wrapper = mount(WorkbenchNotifications, {
      attachTo: attached(),
      props: { session: { currentUser: user }, menus: [], sections: [host], connected: false },
    });
    await flushPromises();
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    try {
      await wrapper.get('button[aria-label="消息通知，共 1 项"]').trigger('click');
      await vi.waitFor(() => expect(dialog()?.textContent).toContain('暂时无法加载板块内容'), {
        interval: 5,
      });
      // Opening a section queues a count refresh. It can coalesce with the panel's invalidation.
      if (entry === 'completed') await vi.advanceTimersByTimeAsync(100);
      expect(host.loadCount).toHaveBeenCalledTimes(onOpen);

      failed = false;
      const retry = [...dialog()!.querySelectorAll('button')].find(
        (element) => element.textContent?.replace(/\s/g, '') === '重试',
      )!;
      retry.click();
      await flushPromises();
      expect(dialog()?.textContent).toContain('宿主版本 0');
      invalidate!();
      await vi.advanceTimersByTimeAsync(100);
      expect(dialog()?.textContent).toContain('宿主版本 1');
      expect(host.loadCount).toHaveBeenCalledTimes(onOpen + 1);

      const staleInvalidate = invalidate!;
      await wrapper.setProps({ session: { currentUser: { ...user, tenantId: 'tenant-b' } } });
      expect(host.loadCount).toHaveBeenCalledTimes(onOpen + 2);
      expect(host.loadCount.mock.lastCall?.[0].currentUser.tenantId).toBe('tenant-b');
      staleInvalidate();
      await vi.advanceTimersByTimeAsync(100);
      expect(host.loadCount).toHaveBeenCalledTimes(onOpen + 2);
    } finally {
      wrapper.unmount();
      vi.useRealTimers();
    }
  },
);

it('re-queries the selected list and updates the visible badge when its count deadline passes', async () => {
  const initial = deferred<NotificationSectionCount>();
  const notices = {
    ...listSection('notices', '公告待签', 2),
    loadCount: vi
      .fn<NotificationSection['loadCount']>()
      .mockReturnValueOnce(initial.promise)
      .mockResolvedValueOnce(1),
  };
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: { session: { currentUser: user }, menus: [], sections: [notices], connected: false },
  });
  await wrapper.get('button[aria-label="消息通知"]').trigger('click');
  await vi.waitFor(() => expect(dialog()?.textContent).toContain('事项 公告待签'));
  expect(notices.loadItems).toHaveBeenCalledOnce();

  vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
  try {
    initial.resolve({ count: 2, refreshAfterMs: 5000 });
    await flushPromises();
    expect(wrapper.find('button[aria-label="消息通知，共 2 项"]').exists()).toBe(true);

    notices.loadItems.mockResolvedValue([{ key: 'updated', title: '尚待签收公告' }]);
    await vi.advanceTimersByTimeAsync(5000);
    await flushPromises();

    expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(true);
    expect(dialog()?.textContent).toContain('尚待签收公告');
    expect(notices.loadCount).toHaveBeenCalledTimes(2);
    expect(notices.loadItems).toHaveBeenCalledTimes(2);
  } finally {
    wrapper.unmount();
    vi.useRealTimers();
  }
});

it('calibrates only the selected count and list on explicit open, switch and reopen', async () => {
  const notices = listSection('notices', '公告待签', 2);
  const workflow = listSection('workflow', '流程待办', 3);
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: { session: { currentUser: user }, menus: [], sections: [notices, workflow], connected: false },
  });
  await flushPromises();

  notices.loadCount.mockResolvedValue(1);
  await wrapper.get('button[aria-label="消息通知，共 5 项"]').trigger('click');
  await vi.waitFor(() => {
    expect(wrapper.find('button[aria-label="消息通知，共 4 项"]').exists()).toBe(true);
    expect(notices.loadItems).toHaveBeenCalledOnce();
  });
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(workflow.loadCount).toHaveBeenCalledOnce();

  workflow.loadCount.mockResolvedValue(4);
  await selectSection('流程待办');
  await vi.waitFor(() => {
    expect(wrapper.find('button[aria-label="消息通知，共 5 项"]').exists()).toBe(true);
    expect(workflow.loadItems).toHaveBeenCalledOnce();
  });
  expect(workflow.loadCount).toHaveBeenCalledTimes(2);

  const bell = wrapper.get('button[aria-label="消息通知，共 5 项"]');
  await bell.trigger('keydown', { key: 'Escape' });
  expect(dialog()).toBeNull();
  // Wait for the real popover's close to finish before reopening by its trigger.
  await vi.waitFor(() =>
    expect(wrapper.find('.workbench-notification-trigger.ant-popover-open').exists()).toBe(false),
  );
  await bell.trigger('click');
  await vi.waitFor(() => {
    expect(workflow.loadCount).toHaveBeenCalledTimes(3);
    expect(workflow.loadItems).toHaveBeenCalledTimes(2);
  });
  expect(notices.loadCount).toHaveBeenCalledTimes(2);
  expect(notices.loadItems).toHaveBeenCalledOnce();
});

it('keeps session-only rows and their count out of source configuration previews', async () => {
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached(),
    props: {
      session: { currentUser: user },
      menus: [],
      connected: false,
      preview: true,
      sections: [listSection('mail', '站内信', 2)],
      immediateNotifications: [
        {
          id: 'live',
          code: 'test',
          title: '真实会话提醒',
          content: '会话内容',
          dismissible: true,
          actions: [],
        },
      ],
    },
  });
  try {
    await vi.waitFor(() =>
      expect(wrapper.get('.notification-trigger-button').attributes('aria-label')).toBe('消息通知，共 2 项'),
    );
    expect(wrapper.text()).toContain('站内信');
    expect(wrapper.text()).not.toContain('真实会话提醒');
    expect(wrapper.find('button[aria-label="即时提醒"]').exists()).toBe(false);
  } finally {
    wrapper.unmount();
  }
});
