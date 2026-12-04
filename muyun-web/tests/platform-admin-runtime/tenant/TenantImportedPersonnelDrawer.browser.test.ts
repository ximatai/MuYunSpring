import { mount } from '@vue/test-utils';
import { h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import {
  createLanguageContext,
  provideLanguageContext,
  type HttpClient,
  type HttpRequestOptions,
} from '@muyun/web-core';
import type { ModulePageDrawerContext } from '@muyun/dynamic-page-runtime';
import { UiSidePanelHost, UiThemeProvider } from '@muyun/vue-ui-antdv';
import TenantImportedPersonnelDrawer from '@/platform-admin-runtime/tenant/TenantImportedPersonnelDrawer.vue';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it('loads the reviewed personnel plan, filters assigned and unresolved people, and confirms that same plan', async () => {
  await page.viewport(974, 774);
  const calls: HttpRequestOptions[] = [];
  const language = createLanguageContext({ languageTag: 'en' });
  const drawerSession = ref(0);
  let completed = false;
  let revision = false;
  const targets = [
    {
      externalId: 'direct',
      organizationId: 'org',
      organization: '本地机构',
      departmentId: 'dept',
      department: '接收部门',
      direct: true,
    },
    {
      externalId: 'mapped',
      organizationId: 'org',
      organization: '本地机构',
      departmentId: 'dept',
      department: '接收部门',
      direct: false,
    },
  ];
  const summary = {
    targets,
    sourceDepartments: [
      { id: 'root', title: '来源事业部' },
      { id: 'missing', parentId: 'root', title: '未导入部门' },
      { id: 'extra', title: '新增分支' },
      { id: 'direct', parentId: 'extra', title: '直属员工' },
      { id: 'mapped', parentId: 'root', title: '导入部门' },
    ],
    counts: [
      { primaryId: 'missing', outcome: 'SKIPPED', reason: 'PRIMARY_NOT_IMPORTED', total: 1 },
      { primaryId: 'direct', outcome: 'CREATED', reason: 'DIRECT_ASSIGNED', total: 1 },
      { primaryId: 'mapped', outcome: 'REUSED', reason: 'SAME_SOURCE_BINDING', total: 25 },
    ],
  };
  const missing = {
    id: 'wl-1',
    title: '只剩兼岗',
    primaryId: 'missing',
    outcome: 'SKIPPED',
    reason: 'PRIMARY_NOT_IMPORTED',
    memberships: ['mapped'],
  };
  const direct = {
    id: 'wl-2',
    title: '直属人员',
    primaryId: 'direct',
    outcome: 'CREATED',
    reason: 'DIRECT_ASSIGNED',
    memberships: [],
  };
  const reused = {
    id: 'wl-3',
    title: '同源账号',
    primaryId: 'mapped',
    outcome: 'REUSED',
    reason: 'SAME_SOURCE_BINDING',
    memberships: [],
  };
  const http: HttpClient = {
    async request(options) {
      calls.push(options);
      const action = options.path.split('/').at(-1);
      if (action === 'providers') return [{ id: 'source', title: '演示目录' }] as never;
      if (action === 'state')
        return {
          policyId: 'policy',
          scopeId: completed ? (revision ? 'revision' : undefined) : 'scope',
          imported: true,
          initialized: completed,
          completedJobId: completed ? 'formal-job' : undefined,
          departments: [{ id: 'root', title: '来源事业部' }],
          activeRootIds: ['root'],
          importedRequest: {
            departmentId: 'root',
            additionalRootIds: completed ? [] : ['extra'],
            positionId: 'position',
            roleId: 'role',
            receivingDepartments: {},
          },
        } as never;
      if (action === 'scopeImpact')
        return { scopeId: revision ? 'revision' : 'scope', runId: 'reviewed' } as never;
      if (action === 'imported-settings')
        return {
          version: 1,
          tenantId: 'tenant-browser',
          provider: 'WeLink',
          loginEnabled: false,
          syncEnabled: false,
          zoneId: 'Asia/Shanghai',
          nodes: [],
        } as never;
      if (action === 'imported-options') return { targets, receivingDepartments: [] } as never;
      if (action === 'imported-people') {
        const query = options.body as { reason?: string; outcome?: string; page: number };
        const [records, total] =
          query.outcome === 'UNPLACED'
            ? [[missing], 1]
            : query.reason === 'DIRECT_ASSIGNED'
              ? [[direct], 1]
              : query.page === 2
                ? [[reused], 27]
                : [
                    [
                      missing,
                      direct,
                      reused,
                      ...Array.from({ length: 22 }, (_, index) => ({
                        ...reused,
                        id: 'sample-' + index,
                        title: 'Sample member ' + index,
                      })),
                    ],
                    27,
                  ];
        return { ...summary, records, total } as never;
      }
      if (action === 'confirmScope') return 'formal-job' as never;
      if (options.path === '/platform.module/platform.job_run/view-context')
        return {
          moduleAlias: 'platform.job_run',
          capabilities: [],
          actions: [{ actionCode: 'view', authorized: true }],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.job_run',
            page: {
              template: 'LIST_DETAIL_CARD',
              detail: {
                display: {
                  viewCode: 'detail',
                  viewKind: 'FORM',
                  fields: [{ fieldRef: { fieldName: 'resultCode' }, label: '结果码', valueType: 'STRING' }],
                },
              },
            },
          },
        } as never;
      if (options.path === '/platform.job_run/actions/formal-job')
        return { recordId: 'formal-job', actions: [{ actionCode: 'view', available: true }] } as never;
      if (options.path === '/platform.job_run/view/formal-job')
        return {
          id: 'formal-job',
          status: 'SUCCEEDED',
          resultCode: 'DIRECTORY_COMPLETED',
          statisticsJson: '{"accountsCreated":0,"accountsReused":25,"people":27,"failedPages":0}',
        } as never;
      throw new Error(`Unexpected request: ${options.path}`);
    },
  };
  const context = {
    record: { id: 'tenant-browser' },
    module: { http, can: () => true },
    setCloseBlocked() {},
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(
    {
      setup() {
        provideLanguageContext(language);
        return () =>
          h(UiThemeProvider, {}, () =>
            h(UiSidePanelHost, { key: drawerSession.value, style: 'height: 100vh' }, () =>
              h(TenantImportedPersonnelDrawer, { context }),
            ),
          );
      },
    },
    { attachTo: document.body },
  );
  try {
    await expect
      .element(
        page.getByRole('region', { name: 'Provisioning preview details' }).getByText('Preview outcome'),
      )
      .toBeVisible();
    await expect
      .element(page.getByText('Primary department not imported. Provisioning deferred.'))
      .toBeVisible();
    await expect.element(page.getByText('Needs review', { exact: true })).toBeVisible();
    await expect.element(page.getByRole('button', { name: 'Confirm provisioning' })).toBeVisible();
    const resultRegion = page.getByRole('region', { name: 'Provisioning preview details' }).element();
    const header = resultRegion.querySelector('thead')!;
    expect(resultRegion.scrollHeight).toBeGreaterThan(resultRegion.clientHeight);
    const top = header.getBoundingClientRect().top;
    resultRegion.scrollTop = 60;
    expect(resultRegion.scrollTop).toBeGreaterThan(0);
    expect(Math.abs(header.getBoundingClientRect().top - top)).toBeLessThan(2);
    const firstHeading = header.querySelector('th')!.getBoundingClientRect();
    const foreground = header.ownerDocument.elementFromPoint(firstHeading.left + 8, firstHeading.top + 8);
    expect(foreground?.closest('thead')).toBe(header);
    expect(getComputedStyle(header).backgroundColor).not.toBe('rgba(0, 0, 0, 0)');
    await expect.element(page.getByText('Existing scope', { exact: true })).toBeVisible();
    await expect
      .element(page.getByText('1 scanned · 1 expected new · 0 expected reused · 0 other'))
      .toBeVisible();
    language.setLanguage('zh-CN');
    await expect.element(page.getByText('追加范围', { exact: true })).toBeVisible();
    await expect.element(page.getByText('1 人 · 预计新增 1 · 预计复用 0 · 其他 0')).toBeVisible();
    await expect.element(page.getByText('同源账号', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '下一页' }).click();
    await expect.element(page.getByText('第 2 / 2 页', { exact: true })).toBeVisible();
    await page.getByText('待处理', { exact: true }).click();
    await expect.element(page.getByText('只剩兼岗', { exact: true })).toBeVisible();
    const details = page.getByRole('region', { name: '开户预览明细' });
    await expect.element(details.getByText('来源事业部 / 未导入部门', { exact: true })).toBeVisible();
    await expect.element(page.getByText('第 1 / 1 页', { exact: true })).toBeVisible();
    await page.getByText('已分配直属员工', { exact: true }).click();
    await expect.element(page.getByText('直属人员', { exact: true })).toBeVisible();
    await expect.element(details.getByText('本地机构 / 接收部门', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '确认开户' }).click();
    await expect.element(page.getByRole('button', { name: '查看开户作业' })).toBeVisible();
    expect(calls.at(-1)?.body).toEqual({ scopeId: 'scope', runId: 'reviewed' });
    expect(
      calls.filter((call) => call.path.endsWith('/imported-people')).map((call) => call.body),
    ).toContainEqual(expect.objectContaining({ outcome: 'UNPLACED', page: 1, size: 25 }));
    completed = true;
    await expect.element(page.getByRole('button', { name: '生成开户预览' })).toBeVisible();
    await expect.element(page.getByRole('button', { name: '刷新状态' })).not.toBeInTheDocument();
    const fields = wrapper.get('.settings .fields').element;
    const root = getComputedStyle(fields).gridTemplateColumns;
    expect(parseFloat(root.split(' ').at(-1)!)).toBeGreaterThan(180);
    await expect.element(page.getByText('来源事业部', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '配置登录与同步' }).click();
    await expect.element(page.getByRole('heading', { name: '配置登录与同步' })).toBeVisible();
    await expect.element(page.getByRole('heading', { name: '扫码登录' })).toBeVisible();
    await page.getByRole('button', { name: '关闭', exact: true }).click();
    await expect.element(page.getByRole('heading', { name: '配置登录与同步' })).not.toBeInTheDocument();
    await expect.element(page.getByText('来源事业部', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '查看最近开户作业' }).click();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).toBeVisible();
    await expect.element(page.getByText('0 人', { exact: true })).toBeVisible();
    await expect.element(page.getByText('25 人', { exact: true })).toBeVisible();
    const skipped = page.getByText('跳过人员', { exact: true }).element().parentElement;
    expect(skipped?.querySelector('dd')?.textContent).toBe('—');
    await expect.element(page.getByText('DIRECTORY_COMPLETED', { exact: true })).not.toBeVisible();
    await page.getByText('运行详情', { exact: true }).click();
    await expect.element(page.getByText('DIRECTORY_COMPLETED', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: '打开作业管理详情' }).click();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).not.toBeInTheDocument();
    await expect.element(page.getByText('DIRECTORY_COMPLETED', { exact: true })).toBeVisible();

    revision = true;
    drawerSession.value++;
    await expect.element(page.getByRole('button', { name: '确认开户' })).toBeVisible();
    await page.getByRole('button', { name: '查看最近开户作业' }).click();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).toBeVisible();
    expect(calls.filter((call) => call.path.endsWith('/imported-people')).at(-1)?.body).toEqual(
      expect.objectContaining({ scopeId: 'revision' }),
    );
  } finally {
    wrapper.unmount();
  }
});
