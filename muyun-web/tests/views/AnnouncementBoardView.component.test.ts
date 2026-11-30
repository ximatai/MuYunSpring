import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, KeepAlive, ref } from 'vue';
import { expect, it, vi } from 'vitest';
import type { WebNotificationSectionChange } from '@muyun/web-contracts';
import { AppError, provideModuleContextConfig, type HttpRequestOptions } from '@muyun/web-core';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { announcementSectionKey } from '@/platform-workbench/announcement/announcementClient';
import AnnouncementBoardView from '@/views/AnnouncementBoardView.vue';

const subscriptions = vi.hoisted(() => ({
  changes: new Set<(event: WebNotificationSectionChange) => void>(),
  recovery: new Set<() => void>(),
}));
vi.mock('@/platform-admin-runtime/realtime', async (original) => ({
  ...(await original<typeof import('@/platform-admin-runtime/realtime')>()),
  subscribeAppNotificationSectionChanges(handler: (event: WebNotificationSectionChange) => void) {
    subscriptions.changes.add(handler);
    return { unsubscribe: () => subscriptions.changes.delete(handler) };
  },
  subscribeAppRealtimeReconnect(handler: () => void) {
    subscriptions.recovery.add(handler);
    return { unsubscribe: () => subscriptions.recovery.delete(handler) };
  },
}));

it('calibrates the active full board and detail on valid pushes, recovery, activation and local expiry', async () => {
  vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
  const active = ref(true);
  const user = ref({ tenantId: 'tenant', userId: 'reader', system: false });
  const expires = Date.now() + 10_000;
  const item = {
    id: 'notice',
    versionId: 'version',
    title: '制度公告',
    versionNumber: 1,
    publishedAt: new Date().toISOString(),
    expiresAt: new Date(expires).toISOString(),
    signatureRequired: true,
    readAt: null,
    signedAt: null,
  };
  const request = vi.fn(async ({ path }: HttpRequestOptions) => {
    const evaluatedAt = new Date().toISOString();
    if (path.endsWith('/page')) {
      return Date.now() < expires
        ? { pages: 1, records: [item], evaluatedAt, nextExpiresAt: item.expiresAt }
        : { pages: 0, records: [], evaluatedAt };
    }
    if (path.endsWith('/read')) return { item, body: '需要签收的正文', evaluatedAt };
    if (Date.now() >= expires) throw new AppError('Unavailable', { status: 404 });
    return { item, evaluatedAt };
  });
  const host = defineComponent({
    setup() {
      provideCurrentUserContext(user);
      provideModuleContextConfig({
        http: { request: <T>(options: HttpRequestOptions) => request(options) as Promise<T> },
      });
      return () =>
        h(KeepAlive, null, () => (active.value ? h(AnnouncementBoardView) : h('p', 'Another tab')));
    },
  });
  const wrapper = mount(host);
  const statuses = () => request.mock.calls.filter(([options]) => options.path.endsWith('/versions/version'));
  const lists = () => request.mock.calls.filter(([options]) => options.path.endsWith('/page'));
  const send = (tenantId: string, sectionKey = announcementSectionKey) => {
    for (const handler of subscriptions.changes) handler({ tenantId, sectionKey });
  };
  try {
    await flushPromises();
    const first = wrapper.get('.announcement-board__row');
    await first.trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('签收此版本');
    expect(subscriptions.changes.size).toBe(1);
    expect(subscriptions.recovery.size).toBe(1);

    send('foreign');
    send('tenant', 'other.key');
    await flushPromises();
    expect(statuses()).toHaveLength(0);
    send('tenant');
    await flushPromises();
    expect(statuses()).toHaveLength(1);
    for (const handler of subscriptions.recovery) handler();
    await flushPromises();
    expect(statuses()).toHaveLength(2);

    active.value = false;
    await flushPromises();
    expect(subscriptions.changes.size).toBe(0);
    expect(subscriptions.recovery.size).toBe(0);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(lists()).toHaveLength(3);
    expect(statuses()).toHaveLength(2);

    active.value = true;
    await flushPromises();
    expect(statuses()).toHaveLength(3);
    expect(lists()).toHaveLength(4);
    await vi.advanceTimersByTimeAsync(5_000);
    await flushPromises();
    expect(statuses()).toHaveLength(4);
    expect(wrapper.text()).toContain('此版本已不可用');
    expect(wrapper.text()).not.toContain('签收此版本');
    expect(wrapper.text()).not.toContain('需要签收的正文');
    await wrapper.get('.announcement-board__back button').trigger('click');
    expect(wrapper.text()).toContain('暂无公告');
    const totalCount = request.mock.calls.length;
    await vi.advanceTimersByTimeAsync(60_000);
    expect(request.mock.calls).toHaveLength(totalCount);

    user.value = { ...user.value, userId: 'new-reader' };
    await flushPromises();
    expect(wrapper.text()).toContain('暂无公告');
    expect(lists().length).toBeGreaterThan(4);
  } finally {
    wrapper.unmount();
    vi.useRealTimers();
  }
  expect(subscriptions.changes.size).toBe(0);
  expect(subscriptions.recovery.size).toBe(0);
});
