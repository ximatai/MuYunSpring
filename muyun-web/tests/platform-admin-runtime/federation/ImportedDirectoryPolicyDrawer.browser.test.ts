import { mount } from '@vue/test-utils';
import { h } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import type { HttpClient, HttpRequestOptions } from '@muyun/web-core';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { UiSidePanelHost, UiThemeProvider } from '@muyun/vue-ui-antdv';
import ImportedDirectoryPolicyDrawer from '@/platform-admin-runtime/federation/ImportedDirectoryPolicyDrawer.vue';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it('shows the confirmed tree first, previews a draft schedule and saves with the record version', async () => {
  await page.viewport(1084, 774);
  const path = '/iam.tenant_identity_policy/policy/imported-settings';
  const calls: HttpRequestOptions[] = [];
  const saved = {
    version: 3,
    tenantId: 'tenant-browser',
    provider: 'WeLink',
    loginEnabled: false,
    syncEnabled: false,
    expression: '0 0 2 * * *',
    zoneId: 'Asia/Shanghai',
    nextRun: null as string | null,
    nodes: [
      { key: 'division', title: '事业部' },
      { key: 'company', title: '分公司', parentKey: 'division' },
      { key: 'assembly', title: '装配分厂', parentKey: 'company' },
      { key: 'supply', title: '供应链', parentKey: 'company' },
      ...Array.from({ length: 213 }, (_, index) => ({
        key: 'team-' + index,
        title: '生产班组 ' + index,
        parentKey: 'assembly',
      })),
    ],
  };
  const nextRun = '2026-12-07T00:00:00Z';
  const recentRun = { id: 'scheduled-job', trigger: 'SCHEDULE', status: 'PARTIAL', finishedAt: nextRun };
  const http: HttpClient = {
    async request(options) {
      calls.push(options);
      if (options.path === path + '/next-run') return { nextRun } as never;
      if (options.path === path && options.method === 'GET') return { ...saved } as never;
      if (options.path === path && options.method === 'POST') {
        const change = options.body as { loginEnabled: boolean; syncEnabled: boolean; expression: string };
        return {
          ...saved,
          ...change,
          version: 4,
          nextRun: change.syncEnabled ? nextRun : null,
          recentRun: change.syncEnabled ? recentRun : undefined,
        } as never;
      }
      if (options.path === '/platform.module/platform.job_run/view-context')
        return {
          moduleAlias: 'platform.job_run',
          capabilities: [],
          actions: [{ actionCode: 'view', authorized: true }],
        } as never;
      if (options.path === '/platform.job_run/actions/scheduled-job')
        return { recordId: 'scheduled-job', actions: [{ actionCode: 'view', available: true }] } as never;
      if (options.path === '/platform.job_run/view/scheduled-job')
        return {
          id: recentRun.id,
          status: recentRun.status,
          resultCode: 'DIRECTORY_UNKNOWN_STATUS',
          statisticsJson: { accountsCreated: 0, accountsReused: 2, people: 4, peopleSkipped: 2 },
        } as never;
      throw new Error(`Unexpected request: ${options.path}`);
    },
  };
  const context = {
    record: { id: 'policy' },
    module: { http, can: () => true },
    setCloseBlocked() {},
    refreshList() {},
    refreshDetailExtensions() {},
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(
    {
      render: () =>
        h(UiThemeProvider, {}, () =>
          h(UiSidePanelHost, { style: 'height: 100vh' }, () => h(ImportedDirectoryPolicyDrawer, { context })),
        ),
    },
    { attachTo: document.body },
  );
  try {
    const tree = page.getByRole('region', { name: '已确认的同步范围' });
    await expect.element(tree.getByText('装配分厂', { exact: true })).toBeVisible();
    await expect.element(tree.getByText('生产班组 0', { exact: true })).not.toBeInTheDocument();
    await expect.element(page.getByText('217 个节点', { exact: true })).toBeVisible();
    await expect.element(page.getByText('尚未运行', { exact: true })).toBeVisible();
    const controls = page.getByRole('heading', { name: '扫码登录' });
    expect(tree.element().getBoundingClientRect().x).toBeLessThan(
      controls.element().getBoundingClientRect().x,
    );
    const save = page.getByRole('button', { name: '保存策略' });
    await page.getByRole('switch', { name: '允许扫码登录' }).click();
    await save.click();
    expect(calls.at(-1)?.body).toEqual({
      version: 3,
      loginEnabled: true,
      syncEnabled: false,
      expression: saved.expression,
    });
    await page.getByRole('switch', { name: '启用定时同步' }).click();
    await expect.element(page.getByText('保存后预计运行', { exact: false })).toHaveTextContent('08:00');
    await save.click();
    expect(calls.at(-1)?.body).toEqual({
      version: 4,
      loginEnabled: true,
      syncEnabled: true,
      expression: saved.expression,
    });
    await expect.element(page.getByText('当前下次运行', { exact: false })).toHaveTextContent('08:00');
    const saveY = save.element().getBoundingClientRect().y;
    const switcher = tree
      .element()
      .querySelector<HTMLElement>('.ant-tree-treenode:has([data-ui-tree-key="assembly"]) .ant-tree-switcher');
    expect(switcher).not.toBeNull();
    switcher!.click();
    const scroll = tree.element() as HTMLElement;
    await expect.poll(() => scroll.scrollHeight > scroll.clientHeight).toBe(true);
    scroll.scrollTop = scroll.scrollHeight;
    expect(scroll.scrollTop).toBeGreaterThan(0);
    expect(save.element().getBoundingClientRect().y).toBe(saveY);
    await expect.element(page.getByText('定时同步 · 部分完成')).toBeVisible();
    await page.getByRole('button', { name: '查看结果' }).click();
    await expect.element(page.getByRole('heading', { name: '同步结果' })).toBeVisible();
    await expect.element(page.getByText('部分完成', { exact: true })).toBeVisible();
    const skipped = page.getByText('跳过人员', { exact: true }).element().parentElement;
    expect(skipped?.querySelector('dd')?.textContent).toBe('2 人');
  } finally {
    wrapper.unmount();
  }
});
