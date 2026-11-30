import { mount } from '@vue/test-utils';
import { createPinia } from 'pinia';
import { expect, it, vi } from 'vitest';
import { page } from 'vitest/browser';
import type { WorkbenchStartupState } from '@muyun/web-contracts';
import type { HttpRequestOptions } from '@muyun/web-core';
import App from '@/App.vue';
import { router, resetMenuRoutes } from '@/app/router';
import { clearAuthToken, saveAuthToken } from '@/platform-admin-runtime/authSession';
import { internalMailRoute } from '@/platform-admin-runtime/internal-mail/internalMailRoute';
import '@/styles.css';

const { request, loadStartup } = vi.hoisted(() => ({ request: vi.fn(), loadStartup: vi.fn() }));
vi.mock('@/platform-admin-runtime/backendHttp', () => ({ createBackendHttpClient: () => ({ request }) }));
vi.mock('@/app/appWorkbenchStartup', () => ({
  usesMockStartup: () => false,
  loadAppWorkbenchStartupState: loadStartup,
}));
vi.mock('@/platform-admin-runtime/realtime', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/platform-admin-runtime/realtime')>()),
  connectAppRealtime: () => ({ disconnect: async () => {} }),
}));

const prefix = '/platform.internal_mail';
const summary = {
  id: 'topic',
  subject: '预算主题',
  sender: { id: 'origin', username: '发件人' },
  activityAt: '2026-11-30T01:00:00Z',
  box: 'INBOX',
};
const startup: WorkbenchStartupState = {
  session: { currentUser: { userId: 'mail-link-test', tenantId: 'tenant-a', system: false } },
  menus: [
    {
      record: {
        id: 'mail',
        title: '站内信',
        moduleAlias: internalMailRoute.moduleAlias,
        schemeId: 'test',
        entryType: 'route',
        route: internalMailRoute.route,
        openMode: 'tab',
      },
      children: [],
    },
    {
      record: {
        id: 'announcements',
        title: '通知公告',
        moduleAlias: 'platform.announcement_board',
        schemeId: 'test',
        entryType: 'route',
        route: '/platform/announcements',
        openMode: 'tab',
      },
      children: [],
    },
  ],
};

it('reopens the same mail from the default workbench bell after a new reply', async () => {
  let unread = true;
  let replied = false;
  const opens = vi.fn(() => {
    unread = false;
    return {
      id: summary.id,
      message: {
        subject: summary.subject,
        body: '初次打开时的正文',
        sender: summary.sender,
        sentAt: summary.activityAt,
        receiptMode: 'NONE',
        receipts: [],
        replies: replied
          ? [{ id: 'reply', author: summary.sender, body: '随后收到的回复', createdAt: summary.activityAt }]
          : [],
      },
    };
  });
  loadStartup.mockResolvedValue(startup);
  request.mockImplementation(async ({ path }: HttpRequestOptions) => {
    if (path === `${prefix}/count`) return { count: Number(unread) };
    if (path === `${prefix}/preview`) return { records: unread ? [summary] : [] };
    if (path === `${prefix}/inbox/page`) return { records: [{ ...summary, unread }], pages: 1 };
    if (path === `${prefix}/inbox/topic/open`) return opens();
    if (path.endsWith('/effective')) return { order: [], business: {} };
    if (path.endsWith('/page') || path.endsWith('/preview')) return { records: [], pages: 0 };
    if (path.endsWith('/count')) return { count: 0 };
    return {};
  });
  saveAuthToken('mail-link-test');
  await router.replace('/');
  const wrapper = mount(App, { attachTo: document.body, global: { plugins: [createPinia(), router] } });
  try {
    const bell = page.getByRole('button', { name: /^消息通知(?:，共 \d+ 项)?$/ });
    const panel = page.getByRole('dialog', { name: '消息通知' });
    const preview = panel.getByRole('button', { name: summary.subject, exact: true });
    await bell.click();
    await expect.element(preview).toBeVisible();
    expect(opens).not.toHaveBeenCalled();
    await preview.click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    await expect.element(workspace.getByText('初次打开时的正文')).toBeVisible();
    await expect.element(workspace.getByRole('heading', { name: summary.subject })).toHaveFocus();
    expect(opens).toHaveBeenCalledOnce();
    await workspace.getByRole('button', { name: /^返\s*回$/ }).click();
    const row = workspace.getByRole('button', { name: summary.subject, exact: true });
    await expect.element(row).toBeVisible();
    await expect.element(row).toHaveFocus();

    // A reply arrived while the user was away. One ordinary restore and preview still leave it unread.
    await router.push('/platform/announcements');
    replied = true;
    unread = true;
    await page.getByTestId('workbench-tab').filter({ hasText: '站内信' }).click();
    await expect.element(row).toBeVisible();
    expect(opens).toHaveBeenCalledOnce();
    await bell.click();
    await expect.element(preview).toBeVisible();
    expect(opens).toHaveBeenCalledOnce();
    await preview.click();
    await expect.element(workspace.getByText('随后收到的回复')).toBeVisible();
    expect(opens).toHaveBeenCalledTimes(2);
  } finally {
    wrapper.unmount();
    clearAuthToken();
    resetMenuRoutes();
    await router.replace('/');
  }
});
