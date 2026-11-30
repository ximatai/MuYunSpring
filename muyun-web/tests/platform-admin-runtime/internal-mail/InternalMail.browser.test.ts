import { mount } from '@vue/test-utils';
import { Modal } from 'ant-design-vue';
import { computed, defineComponent, h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import type { CurrentUser, PageDescriptor, WorkbenchStartupState } from '@muyun/web-contracts';
import {
  AppError,
  provideModuleContextConfig,
  type HttpClient,
  type HttpRequestOptions,
} from '@muyun/web-core';
import AppWorkbenchShell from '@/consumer/AppWorkbenchShell.vue';
import PlatformAdminOutlet from '@/consumer/PlatformAdminOutlet.vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { platformAdminRoutes } from '@/platform-admin-runtime/platformAdminRoutes';
import { createInternalMailNotificationSection } from '@/platform-admin-runtime/internal-mail/internalMailNotificationSection';
import { internalMailRoute } from '@/platform-admin-runtime/internal-mail/internalMailRoute';
import '@/styles.css';

const prefix = '/platform.internal_mail';
const user: CurrentUser = { userId: 'sender', tenantId: 'test-tenant', system: false };
const sender = { id: user.userId, username: '发件人' };
const reader = { id: 'recipient', username: 'reader' };
const instant = '2026-11-30T01:00:00Z';
const signedAt = '2026-11-30T01:02:00Z';
const routes = {
  businessRoutePrefixes: [internalMailRoute.route],
  businessModuleRoutes: { [internalMailRoute.moduleAlias]: internalMailRoute.route },
  businessRouteLayouts: { [internalMailRoute.route]: internalMailRoute.layout },
};

function workbench(handler: (request: HttpRequestOptions, identity: CurrentUser) => unknown) {
  const requests: HttpRequestOptions[] = [];
  const location = ref('/');
  const startup = ref<WorkbenchStartupState>({
    session: { currentUser: user },
    menus: [
      {
        record: {
          id: 'internal-mail',
          title: '站内信',
          moduleAlias: internalMailRoute.moduleAlias,
          schemeId: 'test',
          entryType: 'route',
          route: internalMailRoute.route,
          openMode: 'tab',
        },
        children: [],
      },
    ],
  });
  const http: HttpClient = {
    async request<T>(request: HttpRequestOptions) {
      requests.push(request);
      return handler(request, startup.value.session.currentUser!) as T;
    },
  };
  const section = createInternalMailNotificationSection(http);
  // Use the production route descriptor and outlet with test-owned registration.
  const addedRoute = !platformAdminRoutes.includes(internalMailRoute);
  if (addedRoute) platformAdminRoutes.push(internalMailRoute);
  const Host = defineComponent({
    setup() {
      provideModuleContextConfig({ http });
      provideCurrentUserContext(computed(() => startup.value.session.currentUser));
      return () =>
        h(
          AppWorkbenchShell,
          {
            startup: startup.value,
            'onUpdate:startup': (value) => {
              startup.value = value;
            },
            location: location.value,
            onNavigate: (next) => {
              location.value = next.url;
            },
            resolveOptions: routes,
            notificationSections: [section],
          },
          {
            default: ({ pageDescriptor }: { pageDescriptor?: PageDescriptor }) =>
              h(PlatformAdminOutlet, { descriptor: pageDescriptor }),
          },
        );
    },
  });
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: { stubs: { transition: false, 'transition-group': false } },
  });
  return {
    location,
    requests,
    switchIdentity(next: CurrentUser) {
      startup.value = { ...startup.value, session: { currentUser: next } };
    },
    cleanup() {
      Modal.destroyAll();
      wrapper.unmount();
      if (addedRoute) platformAdminRoutes.splice(platformAdminRoutes.indexOf(internalMailRoute), 1);
    },
  };
}

it('opens the body in one click from a narrow workbench and keeps preview and signing independent', async () => {
  let signed = false;
  let unread = true;
  let reply = '';
  const fixture = workbench(({ path, method, body }) => {
    if (path === `${prefix}/count`) return { count: unread ? 1 : 0 };
    if (path === `${prefix}/inbox/page` || path === `${prefix}/preview`)
      return {
        records: [{ id: 'mail-id', subject: '月度预算', sender, activityAt: instant, unread, box: 'INBOX' }],
        pages: 1,
      };
    if (path === `${prefix}/sent/page`) return { records: [], pages: 0 };
    if (path === `${prefix}/inbox/mail-id/acknowledge`) {
      signed = true;
      return;
    }
    if (path === `${prefix}/inbox/mail-id/replies`) {
      if (!reply) {
        reply = (body as { body: string }).body;
        throw new AppError('Response lost after commit', { code: 'NETWORK_ERROR' });
      }
      return { id: 'reply-id' };
    }
    if (path === `${prefix}/inbox/mail-id/open` && method === 'POST') {
      unread = false;
      return {
        id: 'mail-id',
        message: {
          subject: '月度预算',
          body: '正文须在打开后交付',
          sender,
          sentAt: instant,
          receiptMode: 'ACKNOWLEDGMENT',
          receipts: [
            { recipient: reader, readAt: instant, acknowledgedAt: signed ? signedAt : undefined },
            { recipient: { id: 'other-reader', username: '另一收件人' } },
          ],
          replies: reply
            ? [
                {
                  id: 'reply-id',
                  author: reader,
                  body: reply,
                  bodyFormat: 'rich-text-v1',
                  createdAt: instant,
                },
              ]
            : [],
          mayAcknowledge: !signed,
          mayReply: true,
        },
      };
    }
    throw new Error(`Unexpected request: ${path}`);
  });
  try {
    await page.viewport(375, 660);
    await page.getByRole('button', { name: '消息通知，共 1 项' }).click();
    const bellPanel = page.getByRole('dialog', { name: '消息通知', exact: true });
    await expect.element(bellPanel.getByRole('button', { name: '月度预算', exact: true })).toBeVisible();
    expect(fixture.requests.some(({ path }) => path.endsWith('/open'))).toBe(false);
    await bellPanel.getByRole('button', { name: '月度预算', exact: true }).click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    await expect.element(workspace).toBeVisible();
    await expect.element(bellPanel).not.toBeInTheDocument();
    expect(fixture.location.value).toContain('mailId=mail-id');
    expect(workspace.element().getBoundingClientRect().right).toBeLessThanOrEqual(375);
    await expect.element(workspace.getByText('正文须在打开后交付')).toBeVisible();
    expect(fixture.requests.some(({ path }) => path.endsWith('/open'))).toBe(true);
    expect(fixture.requests.some(({ path }) => path.endsWith('/acknowledge'))).toBe(false);
    await workspace.getByText('收件人（2）', { exact: true }).click();
    const readerReceipt = workspace.getByRole('listitem').filter({ hasText: 'reader' });
    const otherReceipt = workspace.getByRole('listitem').filter({ hasText: '另一收件人' });
    await expect.element(readerReceipt.getByText(/^已读 · /)).toBeVisible();
    await expect.element(readerReceipt.getByText('未签收', { exact: true })).toBeVisible();
    await expect.element(otherReceipt.getByText('未读', { exact: true })).toBeVisible();
    await expect.element(otherReceipt.getByText('未签收', { exact: true })).toBeVisible();
    await workspace.getByRole('button', { name: /^签\s*收$/ }).click();
    await expect.element(workspace.getByRole('button', { name: /^签\s*收$/ })).not.toBeInTheDocument();
    await expect.element(readerReceipt.getByText(/^已读 · /)).toBeVisible();
    await expect.element(readerReceipt.getByText(/^已签收 · /)).toBeVisible();
    await workspace.getByRole('button', { name: /^回\s*复$/ }).click();
    await workspace.getByRole('textbox', { name: '回复' }).fill('已核对预算');
    await workspace.getByRole('button', { name: '发送回复' }).click();
    await expect
      .element(workspace.getByRole('textbox', { name: '回复' }))
      .toHaveAttribute('contenteditable', 'false');
    await workspace.getByRole('button', { name: '重试同一请求' }).click();
    await expect.element(workspace.getByText('已核对预算')).toBeVisible();
    const postReplies = fixture.requests.filter(({ path }) => path.endsWith('/replies'));
    expect(postReplies).toHaveLength(2);
    expect(postReplies[0]?.body).toEqual({
      body: expect.stringContaining('已核对预算'),
      bodyFormat: 'rich-text-v1',
      requestId: expect.any(String),
    });
    expect(postReplies[1]?.body).toEqual(postReplies[0]?.body);
    await workspace.getByRole('button', { name: /^返\s*回$/ }).click();
    await workspace.getByRole('button', { name: '发件箱' }).click();
    await expect.element(workspace.getByText('当前信箱没有站内信')).toBeVisible();
    expect(fixture.requests.some(({ path }) => path.endsWith('/sent/page'))).toBe(true);
  } finally {
    fixture.cleanup();
    await page.viewport(1280, 800);
  }
});

it('chooses recipients, protects the compose draft and retries the same delivery after a lost response', async () => {
  let sent = false;
  const fixture = workbench(({ path, method }) => {
    if (path === `${prefix}/count`) return { count: 0 };
    if (path === `${prefix}/inbox/page` || path === `${prefix}/preview`) return { records: [], pages: 0 };
    if (path === `${prefix}/sent/page`)
      return {
        records: sent ? [{ id: 'new-mail', subject: '月度预算', sender, activityAt: instant }] : [],
        pages: sent ? 1 : 0,
      };
    if (path === `${prefix}/recipients/query`) return { records: [reader], total: 1 };
    if (path === prefix && method === 'POST') {
      if (!sent) {
        sent = true;
        throw new AppError('Response lost after commit', { code: 'NETWORK_ERROR' });
      }
      return { id: 'new-mail' };
    }
    throw new Error(`Unexpected request: ${path}`);
  });
  try {
    await page.viewport(1280, 800);
    await page.getByRole('button', { name: '消息通知', exact: true }).click();
    await page.getByRole('dialog', { name: '消息通知' }).getByRole('button', { name: '查看全部' }).click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    expect(fixture.requests.some(({ path }) => path.endsWith('/open'))).toBe(false);
    await workspace.getByRole('button', { name: /^写\s*信$/ }).click();
    await workspace.getByRole('button', { name: '选择收件人', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: '选择收件人', exact: true });
    await dialog
      .getByRole('row', { name: /reader/ })
      .getByRole('checkbox')
      .click();
    await dialog.getByRole('button', { name: /确\s*认/ }).click();
    await expect.element(dialog).not.toBeInTheDocument();
    await workspace.getByRole('textbox', { name: '主题', exact: true }).fill('月度预算');
    await workspace.getByRole('textbox', { name: '正文', exact: true }).fill('请查阅');

    await page.getByTestId('workbench-tab').click({ button: 'right' });
    await page.getByRole('menuitem', { name: '关闭标签', exact: true }).click();
    await expect.element(page.getByText(/站内信.*存在未保存的更改/)).toBeVisible();
    await page.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect
      .element(workspace.getByRole('textbox', { name: '正文', exact: true }))
      .toHaveTextContent('请查阅');

    await workspace.getByRole('button', { name: /^发\s*送$/ }).click();
    await expect.element(workspace.getByText(/发送结果尚未确认/)).toBeVisible();
    await expect
      .element(workspace.getByRole('textbox', { name: '正文', exact: true }))
      .toHaveAttribute('contenteditable', 'false');
    await workspace.getByRole('button', { name: '重试同一请求' }).click();
    await expect.element(workspace.getByRole('button', { name: '月度预算', exact: true })).toBeVisible();
    const posts = fixture.requests.filter(({ path, method }) => path === prefix && method === 'POST');
    expect(posts).toHaveLength(2);
    expect(posts[1]?.body).toEqual(posts[0]?.body);
    expect(posts[0]?.body).toEqual({
      requestId: expect.any(String),
      subject: '月度预算',
      body: expect.stringContaining('请查阅'),
      bodyFormat: 'rich-text-v1',
      recipients: { userIds: ['recipient'] },
      receiptMode: 'NONE',
      repliesAllowed: true,
    });
  } finally {
    fixture.cleanup();
    await page.viewport(1280, 800);
  }
});

it.each([
  { originalBody: `${'正文\r\n'.repeat(4096)}<b>最后一行</b>`, bodyFormat: undefined },
  {
    originalBody: JSON.stringify({
      type: 'doc',
      content: [{ type: 'heading', attrs: { level: 2 }, content: [{ type: 'text', text: '标题正文' }] }],
    }),
    bodyFormat: 'rich-text-v2',
  },
])(
  'saves a subject-only revision without serializing the saved body ($bodyFormat)',
  async ({ originalBody, bodyFormat }) => {
    let subject = '原主题';
    const fixture = workbench((request) => {
      const { path, body, method } = request;
      if (path === `${prefix}/count`) return { count: 0 };
      if (path === `${prefix}/inbox/page` || path === `${prefix}/preview`) return { records: [], pages: 0 };
      if (path === `${prefix}/sent/page`)
        return { records: [{ id: 'mail-id', subject, sender, activityAt: instant }], pages: 1 };
      if (path === `${prefix}/sent/mail-id/open`) {
        return {
          id: 'mail-id',
          message: {
            subject,
            body: originalBody,
            bodyFormat,
            sender,
            sentAt: instant,
            receiptMode: 'NONE',
            receipts: [{ recipient: reader }],
            replies: [],
            mayReviseOrRecall: true,
          },
        };
      }
      if (path === `${prefix}/sent/mail-id` && method === 'PATCH') {
        subject = (body as { subject: string }).subject;
        return;
      }
      throw new Error(`Unexpected request: ${path}`);
    });
    try {
      await page.getByRole('button', { name: '消息通知', exact: true }).click();
      await page.getByRole('dialog', { name: '消息通知' }).getByRole('button', { name: '查看全部' }).click();
      const workspace = page.getByRole('region', { name: '站内信', exact: true });
      await workspace.getByRole('button', { name: '发件箱' }).click();
      await workspace.getByRole('button', { name: '原主题' }).click();
      await workspace.getByRole('button', { name: /^修\s*改$/ }).click();
      const body = workspace.getByRole('textbox', { name: '正文', exact: true });
      if (bodyFormat) {
        await expect.element(body).toHaveTextContent('标题正文');
        expect(body.element().querySelector('h2')).not.toBeNull();
      } else {
        await expect.element(body).toHaveValue(originalBody.replaceAll('\r\n', '\n'));
        await expect.element(workspace.getByText(/此正文使用纯文本编辑/)).toBeVisible();
      }
      await workspace.getByRole('textbox', { name: '主题', exact: true }).fill('新主题');
      await workspace.getByRole('button', { name: '保存修改' }).click();
      await expect.element(workspace.getByRole('heading', { name: '新主题' })).toBeVisible();
      expect(fixture.requests.filter(({ method }) => method === 'PATCH').map(({ body }) => body)).toEqual([
        { subject: '新主题' },
      ]);
    } finally {
      fixture.cleanup();
    }
  },
);

it('discards a previous identity’s pending body when the workbench switches tenants', async () => {
  let resolveOldBody!: (value: unknown) => void;
  const oldBody = new Promise((resolve) => {
    resolveOldBody = resolve;
  });
  const fixture = workbench(({ path }, identity) => {
    if (path === `${prefix}/count`) return { count: 0 };
    if (path === `${prefix}/preview`) return { records: [] };
    if (path === `${prefix}/inbox/page`)
      return {
        records:
          identity === user || identity.userId === user.userId
            ? [{ id: 'old-mail', subject: '上一租户主题', sender, activityAt: instant, unread: true }]
            : [],
        pages: 1,
      };
    if (path === `${prefix}/inbox/old-mail/open`) return oldBody;
    throw new Error(`Unexpected request: ${path}`);
  });
  try {
    await page.getByRole('button', { name: '消息通知', exact: true }).click();
    await page.getByRole('dialog', { name: '消息通知' }).getByRole('button', { name: '查看全部' }).click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    await workspace.getByRole('button', { name: '上一租户主题', exact: true }).click();
    const open = fixture.requests.find(({ path }) => path.endsWith('/old-mail/open'));
    expect(open?.query).toEqual({ richText: true, richTextVersion: 2 });
    expect(open?.signal?.aborted).toBe(false);
    fixture.switchIdentity({ userId: 'other', tenantId: 'other-tenant', system: false });
    await expect.element(workspace.getByText('当前信箱没有站内信')).toBeVisible();
    expect(open?.signal?.aborted).toBe(true);
    resolveOldBody({
      id: 'old-mail',
      message: {
        subject: '上一租户主题',
        body: '上一租户正文',
        sender,
        sentAt: instant,
        receiptMode: 'NONE',
        receipts: [],
        replies: [],
      },
    });
    await oldBody;
    await expect.element(workspace.getByText('上一租户正文')).not.toBeInTheDocument();
  } finally {
    fixture.cleanup();
  }
});

it('removes an unread inbox item from the list without opening or acknowledging it', async () => {
  let removed = false;
  const fixture = workbench(({ path, method }) => {
    if (path.endsWith('/count')) return { count: Number(!removed) };
    if (path.endsWith('/page') || path.endsWith('/preview')) {
      return {
        records: removed
          ? []
          : [{ id: 'unread', subject: '尚未阅读', sender, activityAt: instant, unread: true, box: 'INBOX' }],
        pages: Number(!removed),
      };
    }
    if (path === `${prefix}/inbox/unread` && method === 'DELETE') {
      removed = true;
      return;
    }
    throw new Error(`Unexpected request: ${path}`);
  });
  try {
    await page.getByRole('button', { name: '消息通知，共 1 项' }).click();
    await page.getByRole('dialog', { name: '消息通知' }).getByRole('button', { name: '查看全部' }).click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    const row = workspace.getByRole('listitem').filter({ hasText: '尚未阅读' });
    await expect.element(row.getByText(/未读/)).toBeVisible();
    await row.getByRole('button', { name: /^删\s*除$/ }).click();
    const confirmation = page.getByRole('dialog').filter({ hasText: '确认从当前信箱删除这条记录' });
    await confirmation.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect.element(confirmation).not.toBeInTheDocument();
    await expect.element(row).toBeVisible();
    expect(removed).toBe(false);
    await row.getByRole('button', { name: /^删\s*除$/ }).click();
    await confirmation.getByRole('button', { name: /^删\s*除$/ }).click();
    await expect.element(workspace.getByText('当前信箱没有站内信')).toBeVisible();
    expect(removed).toBe(true);
    expect(fixture.requests.some(({ path }) => /\/(open|acknowledge)$/.test(path))).toBe(false);
  } finally {
    fixture.cleanup();
  }
});

it('protects an unsent reply before revising the original and restores list focus', async () => {
  const summary = { id: 'editable', subject: '可修改主题', sender, activityAt: instant, box: 'SENT' };
  const fixture = workbench(({ path }) => {
    if (path.endsWith('/count')) return { count: 0 };
    if (path.endsWith('/inbox/page') || path.endsWith('/preview')) return { records: [], pages: 0 };
    if (path.endsWith('/sent/page')) return { records: [summary], pages: 1 };
    if (path.endsWith('/sent/editable/open')) {
      return {
        id: summary.id,
        message: {
          subject: summary.subject,
          body: '原文',
          sender,
          sentAt: instant,
          receiptMode: 'NONE',
          receipts: [{ recipient: reader }],
          replies: [],
          mayReply: true,
          mayReviseOrRecall: true,
        },
      };
    }
    if (path.endsWith('/sent/editable/replies')) {
      throw new AppError('Response lost after commit', { code: 'NETWORK_ERROR' });
    }
    throw new Error(`Unexpected request: ${path}`);
  });
  try {
    await page.getByRole('button', { name: '消息通知', exact: true }).click();
    await page.getByRole('dialog', { name: '消息通知' }).getByRole('button', { name: '查看全部' }).click();
    const workspace = page.getByRole('region', { name: '站内信', exact: true });
    await workspace.getByRole('button', { name: '发件箱' }).click();
    const row = workspace.getByRole('button', { name: summary.subject, exact: true });
    await row.click();
    await workspace.getByRole('button', { name: /^回\s*复$/ }).click();
    const reply = workspace.getByRole('textbox', { name: '回复' });
    await reply.fill('未发送回复');
    const revise = workspace.getByRole('button', { name: /^修\s*改$/ });
    await revise.click();
    const discard = page.getByRole('dialog').filter({ hasText: '放弃草稿' });
    await discard.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect.element(discard).not.toBeInTheDocument();
    await expect.element(reply).toHaveTextContent('未发送回复');

    await revise.click();
    await discard.getByRole('button', { name: '放弃草稿' }).click();
    await expect.element(workspace.getByRole('textbox', { name: '正文' })).toHaveTextContent('原文');
    await workspace.getByRole('textbox', { name: '正文' }).fill('未保存修订');
    const back = workspace.getByRole('button', { name: /^返\s*回$/ });
    await back.click();
    await discard.getByRole('button', { name: /^取\s*消$/ }).click();
    await expect.element(discard).not.toBeInTheDocument();
    await expect.element(workspace.getByRole('textbox', { name: '正文' })).toHaveTextContent('未保存修订');
    await back.click();
    await discard.getByRole('button', { name: '放弃草稿' }).click();
    await expect.element(workspace.getByText('原文', { exact: true })).toBeVisible();
    await expect.element(reply).not.toBeInTheDocument();

    await workspace.getByRole('button', { name: /^回\s*复$/ }).click();
    await reply.fill('投递结果待确认');
    await workspace.getByRole('button', { name: '发送回复' }).click();
    await expect.element(workspace.getByRole('button', { name: '重试同一请求' })).toBeVisible();
    await expect.element(revise).toBeDisabled();
    await back.click();
    await expect.element(discard.getByText(/原发送结果尚未确认/)).toBeVisible();
    await discard.getByRole('button', { name: '放弃草稿' }).click();
    await expect.element(row).toHaveFocus();

    await userEvent.keyboard('{Enter}');
    await expect.element(workspace.getByRole('heading', { name: summary.subject })).toHaveFocus();
    await back.click();
    await expect.element(row).toHaveFocus();
  } finally {
    fixture.cleanup();
  }
});
