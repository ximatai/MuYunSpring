import { mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page, userEvent } from 'vitest/browser';
import {
  provideModuleContextConfig,
  providePlatformTimeZoneContext,
  type HttpRequestOptions,
} from '@muyun/web-core';
import { UiSidePanelHost } from '@muyun/vue-ui-antdv';
import AnnouncementManagementView from '@/views/AnnouncementManagementView.vue';
import '@/styles.css';

it('opens a published announcement from the management table and guards the tab-scoped editor on a narrow screen', async () => {
  const item = {
    id: 'policy',
    title: '冬季施工现场安全巡查要求',
    updatedAt: '2026-11-30T01:15:00Z',
    currentVersionNumber: 2,
    currentVersionId: 'v2',
    revision: 2,
    draftPending: false,
  };
  const draft = {
    title: item.title,
    body: '各班组在开工前完成现场巡查并记录结果。',
    expiresAt: '2026-12-01T00:00:00Z',
    visibility: { everyone: true },
    signatureRequired: true,
    signatureAudience: { everyone: true },
  };
  const version = { id: 'v2', title: item.title, versionNumber: 2, publishedAt: item.updatedAt };
  async function request<T>({ path }: HttpRequestOptions): Promise<T> {
    if (path.endsWith('/access')) return { edit: true, publish: true, withdraw: true } as T;
    if (path.endsWith('/receipts/page'))
      return {
        records: [
          {
            userId: 'receipt-actor-id',
            userLabel: '值班人员',
            readAt: item.updatedAt,
            signedAt: null,
            signatureRequired: true,
          },
        ],
        pages: 1,
        total: 1,
      } as T;
    if (path.endsWith('/page')) return { records: [item], pages: 1, total: 1 } as T;
    if (path.endsWith('/versions/v2'))
      return {
        version,
        content: draft,
        scheduledAt: null,
        publishedBy: 'publishing-actor-id',
        publisherLabel: '安全管理处',
        requiredCount: 1,
        readCount: 1,
        signedCount: 0,
      } as T;
    if (path.endsWith('/policy')) return { item, draft, versions: [version] } as T;
    throw new Error(path);
  }
  const host = defineComponent({
    setup() {
      provideModuleContextConfig({ http: { request } });
      providePlatformTimeZoneContext(ref('America/New_York'));
      return () => h(UiSidePanelHost, { style: 'height: 100vh' }, () => h(AnnouncementManagementView));
    },
  });
  await page.viewport(1040, 760);
  const wrapper = mount(host, {
    attachTo: document.body,
    global: { stubs: { transition: false, 'transition-group': false } },
  });
  try {
    const row = page.getByRole('row').filter({ hasText: item.title });
    await expect.element(row.getByText('2026-11-29 20:15')).toBeVisible();
    await page.screenshot({ path: '../../test-results/announcement-management-table.png' });
    await row.getByRole('button', { name: item.title }).click();
    await expect.element(page.getByText('有效期至 (America/New_York)')).toBeVisible();
    await page.getByRole('button', { name: /第 2 版/ }).click();
    await expect.element(page.getByRole('row').filter({ hasText: '值班人员' })).toBeVisible();
    await expect.element(page.getByText('安全管理处', { exact: false })).toBeVisible();
    await page.screenshot({ path: '../../test-results/announcement-management-drawer.png' });
    await page.viewport(390, 760);
    const title = page.getByRole('textbox', { name: /标题/ });
    await title.fill('调整巡查要求');
    await page.getByRole('button', { name: '关闭', exact: true }).click();
    const confirm = page.getByRole('dialog').filter({ hasText: '放弃未保存的草稿改动？' });
    await confirm.getByRole('button', { name: /取\s*消/ }).click();
    await expect.element(title).toHaveValue('调整巡查要求');
    const b = title.element().getBoundingClientRect();
    expect(b.left).toBeGreaterThanOrEqual(0);
    expect(b.right).toBeLessThanOrEqual(window.innerWidth);
  } finally {
    wrapper.unmount();
  }
});

it('searches all four announcement audience sources, saves selected IDs and rehydrates readable labels', async () => {
  const scopes = [
    { key: 'organizations', label: '机构', title: '北区分部', id: 'org-one', field: 'organizationIds' },
    { key: 'departments', label: '部门', title: '设施科', id: 'dept-one', field: 'departmentIds' },
    { key: 'positions', label: '岗位', title: '联络岗', id: 'job-one', field: 'positionIds' },
    { key: 'users', label: '用户', title: 'shift-lead', id: 'user-one', field: 'userIds' },
  ];
  const item = {
    id: 'audience-draft',
    title: '值班公告',
    revision: 0,
    currentVersionNumber: 0,
    currentVersionId: null,
    draftPending: true,
    updatedAt: '2026-11-30T02:00:00Z',
  };
  let saved: Record<string, unknown> | undefined;
  const searched = new Set<string>();
  const resolved = new Set<string>();
  async function request<T>({ path, body }: HttpRequestOptions): Promise<T> {
    if (path.endsWith('/access')) return { edit: true } as T;
    if (path.endsWith('/page')) return { pages: 1, records: saved ? [item] : [] } as T;
    if (path.endsWith('/drafts')) {
      saved = JSON.parse(JSON.stringify(body)) as Record<string, unknown>;
      return { data: item } as T;
    }
    if (path.endsWith('/audience-draft')) return { item, draft: saved, versions: [] } as T;
    for (const scope of scopes) {
      const candidate = { id: scope.id, title: scope.title };
      if (path === `/platform.announcement/audience/${scope.key}/search`) {
        const { keyword } = body as { keyword: string };
        if (keyword !== scope.title) return { records: [], total: 0 } as T;
        searched.add(scope.key);
        return { records: [candidate], total: 1 } as T;
      }
      if (path === `/platform.announcement/audience/${scope.key}/resolve`) {
        expect(body).toEqual({ ids: [scope.id] });
        resolved.add(scope.key);
        return { records: [candidate] } as T;
      }
    }
    throw new Error(path);
  }
  const host = defineComponent({
    setup() {
      provideModuleContextConfig({ http: { request } });
      return () => h(UiSidePanelHost, { style: 'height: 100vh' }, () => h(AnnouncementManagementView));
    },
  });
  await page.viewport(1440, 900);
  const wrapper = mount(host, {
    attachTo: document.body,
    global: { stubs: { transition: false, 'transition-group': false } },
  });
  try {
    await page.getByRole('button', { name: '新建公告' }).click();
    await page.getByRole('textbox', { name: /标题/ }).fill(item.title);
    for (const scope of scopes) {
      await page.getByRole('button', { name: scope.label, exact: true }).click();
      const picker = page.getByRole('dialog', { name: scope.label, exact: true });
      const search = picker.getByRole('textbox', { name: '搜索', exact: true });
      await search.fill(scope.title);
      await userEvent.keyboard('{Enter}');
      await picker.getByRole('row').filter({ hasText: scope.title }).getByRole('checkbox').click();
      await picker.getByRole('button', { name: /确\s*认/ }).click();
      await expect
        .poll(() =>
          Array.from(document.querySelectorAll('.ant-modal-wrap')).every(
            (modal) => getComputedStyle(modal).display === 'none',
          ),
        )
        .toBe(true);
    }
    await page.getByRole('button', { name: '保存草稿' }).click();
    await expect
      .poll(() => saved?.visibility)
      .toMatchObject(Object.fromEntries(scopes.map((scope) => [scope.field, [scope.id]])));
    expect(searched.size).toBe(4);
    await page.getByRole('button', { name: '关闭', exact: true }).click();
    await expect.poll(() => document.querySelector('.ant-drawer-open')).toBeNull();
    resolved.clear();
    await page
      .getByRole('row')
      .filter({ hasText: item.title })
      .getByRole('button', { name: item.title })
      .click();
    await expect.poll(() => resolved.size).toBe(4);
    for (const scope of scopes) {
      await expect
        .element(page.getByRole('group', { name: '可见范围' }).getByText(scope.title, { exact: true }))
        .toBeVisible();
    }
  } finally {
    wrapper.unmount();
  }
});
