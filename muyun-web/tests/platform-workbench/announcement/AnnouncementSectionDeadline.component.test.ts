import { flushPromises, mount } from '@vue/test-utils';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';
import { expect, it, vi } from 'vitest';
import WorkbenchNotifications from '@/platform-workbench/WorkbenchNotifications.vue';
import { announcementBoardAlias } from '@/platform-workbench/announcement/announcementClient';
import { createAnnouncementNotificationSection } from '@/platform-workbench/announcementNotificationSection';

it('clears the actual announcement badge and visible pending list at expiry without a push', async () => {
  const original = {
    id: 'notice',
    versionId: 'version',
    title: '即将到期的现场须知',
    versionNumber: 1,
    publishedAt: new Date().toISOString(),
    signatureRequired: true,
    readAt: null,
    signedAt: null,
  };
  let firstEvaluatedAt: number | undefined;
  let deadline = Number.POSITIVE_INFINITY;
  let completeCount: (response: unknown) => void = () => {};
  const pendingCount = new Promise((resolve) => {
    completeCount = resolve;
  });
  const expiredRequests: string[] = [];
  const request = vi.fn(async ({ path }: HttpRequestOptions) => {
    const time = Date.now();
    if (time >= deadline) expiredRequests.push(path);
    if (path === '/platform.announcement_board/pending/count') {
      if (firstEvaluatedAt === undefined) {
        firstEvaluatedAt = time;
        deadline = time + 5000;
        return pendingCount;
      }
      return {
        count: time >= deadline ? 0 : 1,
        evaluatedAt: new Date(time).toISOString(),
        nextExpiresAt: time >= deadline ? null : new Date(deadline).toISOString(),
      };
    }
    if (path === '/platform.announcement_board/page') {
      return {
        pages: 1,
        records: time >= deadline ? [] : [{ ...original, expiresAt: new Date(deadline).toISOString() }],
      };
    }
    throw new Error(`Unexpected path ${path}`);
  });
  const http: HttpClient = { request: <T>(options: HttpRequestOptions) => request(options) as Promise<T> };
  const attached = document.body.appendChild(document.createElement('div'));
  const wrapper = mount(WorkbenchNotifications, {
    attachTo: attached,
    props: {
      connected: false,
      session: { currentUser: { userId: 'reader', tenantId: 'tenant', system: false } },
      menus: [
        {
          record: {
            id: 'announcements',
            title: '公告栏',
            schemeId: 'main',
            moduleAlias: announcementBoardAlias,
          },
          children: [],
        },
      ],
      sections: [createAnnouncementNotificationSection(http)],
    },
  });
  const dialog = () => document.querySelector('.workbench-notifications[role="dialog"]');

  try {
    await wrapper.get('button[aria-label="消息通知"]').trigger('click');
    await vi.waitFor(() => expect(dialog()?.textContent).toContain(original.title));

    vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'] });
    completeCount({
      count: 1,
      evaluatedAt: new Date(firstEvaluatedAt!).toISOString(),
      nextExpiresAt: new Date(deadline).toISOString(),
    });
    const safeDeadline = Date.now() + 5000;
    await vi.advanceTimersByTimeAsync(100);
    await flushPromises();
    expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(true);

    await vi.advanceTimersByTimeAsync(safeDeadline - Date.now());
    await flushPromises();
    expect(wrapper.find('button[aria-label="消息通知，共 1 项"]').exists()).toBe(false);
    expect(dialog()?.textContent).toContain('没有待签公告');
    expect(dialog()?.textContent).not.toContain(original.title);
    expect(expiredRequests).toEqual([
      '/platform.announcement_board/pending/count',
      '/platform.announcement_board/page',
    ]);
  } finally {
    wrapper.unmount();
    attached.remove();
    vi.useRealTimers();
  }
});
