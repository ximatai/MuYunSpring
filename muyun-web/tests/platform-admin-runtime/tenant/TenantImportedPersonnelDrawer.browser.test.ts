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
import {
  configureModulePageEnhancementContributions,
  type ModulePageDrawerContext,
} from '@muyun/dynamic-page-runtime';
import { jobRunPageEnhancement } from '@/platform-admin-runtime/jobRunPageEnhancement';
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
  let previewExpired = false;
  let unknownPreview = false;
  let settingsPolicy: string | undefined;
  let revision = false;
  let resumingFormal = false;
  let edited = false;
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
  let addedDepartment = false;
  let discardAfterStaging = false;
  let previewReceipt: string | undefined;
  let formalStatus = 'PENDING';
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
      { primaryId: 'mapped', outcome: 'CONFLICT', reason: 'ACCOUNT_CONFLICT', total: 1 },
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
  const conflict = {
    id: 'wl-4',
    title: '已有绑定',
    primaryId: 'mapped',
    outcome: 'CONFLICT',
    reason: 'ACCOUNT_CONFLICT',
    memberships: [],
  };
  const http: HttpClient = {
    async request(options) {
      calls.push(options);
      const action = options.path.split('/').at(-1)?.split('?')[0];
      if (action === 'providers') return [{ id: 'source', title: '演示目录' }] as never;
      if (action === 'state')
        return {
          policyId: 'policy',
          scopeId: edited ? 'replacement' : completed ? (revision ? 'revision' : undefined) : 'scope',
          imported: true,
          initialized: completed,
          completedJobId: completed ? 'formal-job' : undefined,
          previewJobId: previewReceipt,
          jobId: resumingFormal ? 'formal-job' : undefined,
          discardable: resumingFormal && formalStatus === 'FAILED',
          departments: [
            { id: 'root', title: '来源事业部' },
            { id: 'extra', title: '新增分支' },
          ],
          activeRootIds: ['root'],
          importedRequest: {
            departmentId: 'root',
            additionalRootIds: completed ? [] : ['extra'],
            positionId: 'position',
            roleId: 'role',
            receivingDepartments: edited ? { org: 'dept' } : {},
          },
        } as never;
      if (action === 'scopeImpact')
        return (
          previewExpired || unknownPreview
            ? {}
            : { scopeId: edited ? 'replacement' : revision ? 'revision' : 'scope', runId: 'reviewed' }
        ) as never;
      if (action === 'preview') {
        previewExpired = false;
        previewReceipt = unknownPreview ? 'preview-blocked' : 'preview-job';
        return previewReceipt as never;
      }
      if (
        options.path === '/platform.job_run/view/preview-job' ||
        options.path === '/platform.job_run/view/preview-blocked'
      )
        return (
          unknownPreview
            ? {
                id: 'preview-blocked',
                status: 'PARTIAL',
                resultCode: 'DIRECTORY_UNKNOWN_STATUS',
                statisticsJson: '{"people":469,"unknownStatus":46}',
              }
            : { id: 'preview-job', status: 'SUCCEEDED' }
        ) as never;
      if (action === 'imported-options')
        return {
          targets,
          receivingDepartments: [
            targets[0],
            ...(addedDepartment
              ? [
                  {
                    ...targets[0],
                    departmentId: 'new-dept',
                    department: '新建下级部门',
                    departmentParentId: 'dept',
                  },
                ]
              : []),
          ],
        } as never;
      if (action === 'stage-imported') {
        if (discardAfterStaging) {
          revision = false;
          previewReceipt = undefined;
          return 'discarded-preview' as never;
        }
        edited = true;
        previewReceipt = 'preview-job';
        return previewReceipt as never;
      }
      if (action === 'imported-people') {
        const query = options.body as { reason?: string; outcome?: string; page: number };
        const [records, total] =
          query.outcome === 'CONFLICT'
            ? [[conflict], 1]
            : query.outcome === 'UNPLACED'
              ? [[missing], 1]
              : query.reason === 'DIRECT_ASSIGNED'
                ? [[direct], 1]
                : query.page === 2
                  ? [[reused, conflict], 28]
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
                      28,
                    ];
        return { ...summary, records, total } as never;
      }
      if (action === 'confirmScope') return 'formal-job' as never;
      if (options.path === '/platform.module/platform.job_run/view-context')
        return {
          moduleAlias: 'platform.job_run',
          capabilities: [],
          actions: [
            { actionCode: 'view', authorized: true },
            ...['cancel', 'retry'].map((actionCode) => ({
              actionCode,
              actionLevel: 'RECORD',
              category: 'CUSTOM',
              authorized: true,
            })),
          ],
          uiDescriptor: {
            schemaVersion: '1',
            moduleAlias: 'platform.job_run',
            page: {
              template: 'LIST_DETAIL_CARD',
              managedActions: true,
              actions: [
                { actionCode: 'cancel', title: '取消运行' },
                { actionCode: 'retry', title: '重试失败运行' },
              ].map(({ actionCode, title }) => ({
                actionCode,
                title,
                anchor: 'DETAIL',
                operation: 'INVOKE',
                invocation: {
                  method: 'POST',
                  path: '/platform.job_run/{recordId}/' + actionCode,
                  input: 'NONE',
                },
              })),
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
        return {
          recordId: 'formal-job',
          actions: [
            { actionCode: 'view', available: true },
            { actionCode: 'cancel', available: formalStatus === 'RUNNING' },
            { actionCode: 'retry', available: false },
          ],
        } as never;
      if (options.path === '/platform.job_run/view/formal-job') {
        if (formalStatus !== 'SUCCEEDED') return { id: 'formal-job', status: formalStatus } as never;
        return {
          id: 'formal-job',
          status: 'SUCCEEDED',
          resultCode: 'DIRECTORY_COMPLETED',
          statisticsJson: '{"accountsCreated":0,"accountsReused":25,"people":27,"failedPages":0}',
        } as never;
      }
      throw new Error(`Unexpected request: ${options.path}`);
    },
  };
  const context = {
    record: { id: 'tenant-browser' },
    module: { http, can: () => true },
    setCloseBlocked() {},
  } as unknown as ModulePageDrawerContext;
  configureModulePageEnhancementContributions('job-run-browser-test', [jobRunPageEnhancement]);
  const wrapper = mount(
    {
      setup() {
        provideLanguageContext(language);
        return () =>
          h(UiThemeProvider, {}, () =>
            h(UiSidePanelHost, { key: drawerSession.value, style: 'height: 100vh' }, () =>
              h(TenantImportedPersonnelDrawer, {
                context,
                openSettings: (id) => (settingsPolicy = id),
                openPage: (descriptor) => {
                  if (
                    'moduleAlias' in descriptor.target &&
                    descriptor.target.moduleAlias === 'iam.department'
                  )
                    addedDepartment = true;
                },
              }),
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
    const confirm = page.getByRole('button', { name: '确认开户' });
    await expect.element(confirm).toBeDisabled();
    await expect.element(page.getByRole('button', { name: '配置登录与同步' })).not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '查看最近开户作业' })).not.toBeInTheDocument();
    await page.getByRole('button', { name: '修改开户配置' }).click();
    await expect.element(page.getByRole('heading', { name: '开户配置' })).toBeVisible();
    await expect.element(confirm).not.toBeInTheDocument();
    const fields = wrapper.get('.settings .fields').element;
    expect(parseFloat(getComputedStyle(fields).gridTemplateColumns.split(' ').at(-1)!)).toBeGreaterThan(180);
    await expect.element(page.getByRole('button', { name: '生成开户预览' })).toBeDisabled();
    await page.getByRole('button', { name: '返回预览' }).click();
    expect(calls.some(({ path }) => /\/(cancel|stage-imported)$/.test(path))).toBe(false);
    await page.getByRole('button', { name: '查看冲突' }).click();
    await expect.element(details.getByText('已有绑定', { exact: true })).toBeVisible();
    const handle = page.getByRole('button', { name: '处理冲突' });
    await handle.click();
    const conflictDialog = page.getByRole('dialog', { name: '处理冲突' });
    await conflictDialog.getByRole('button', { name: /取\s*消/ }).click();
    await expect.element(confirm).toBeDisabled();
    await handle.click();
    const skip = conflictDialog.getByRole('button', { name: '跳过本批冲突人员' });
    await skip.click();
    await expect.element(confirm).toBeEnabled();
    await page.getByRole('button', { name: '撤销跳过' }).click();
    await expect.element(confirm).toBeDisabled();
    expect(calls.some(({ path }) => path.endsWith('/confirmScope'))).toBe(false);
    await handle.click();
    await skip.click();
    previewExpired = true;
    await confirm.click();
    await expect.element(page.getByRole('button', { name: '重新生成预览' })).toBeVisible();
    expect(calls.some(({ path }) => path.endsWith('/confirmScope'))).toBe(false);
    unknownPreview = true;
    await page.getByRole('button', { name: '重新生成预览' }).click();
    await expect.element(page.getByRole('heading', { name: '预览已结束，无法确认开户' })).toBeVisible();
    await expect.element(page.getByText('已扫描 469 人。')).toBeVisible();
    await expect.element(page.getByText('有 46 人的来源状态无法识别，本次未创建账号。')).toBeVisible();
    await expect.element(confirm).not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '预览作业详情' })).toBeVisible();
    drawerSession.value++;
    await expect.element(page.getByRole('heading', { name: '预览已结束，无法确认开户' })).toBeVisible();
    await expect.element(page.getByRole('button', { name: '预览作业详情' })).toBeVisible();

    unknownPreview = false;
    await page.getByRole('button', { name: '重新生成预览' }).click();
    await expect.element(confirm).toBeVisible();
    await expect.element(page.getByRole('button', { name: '预览作业详情' })).toBeVisible();
    expect(calls.filter(({ path }) => path.includes('/preview?expectedScopeId=scope'))).toHaveLength(2);
    expect(calls.some(({ path }) => /\/(cancel|stage-imported)$/.test(path))).toBe(false);
    await page.getByRole('button', { name: '查看冲突' }).click();
    await handle.click();
    await skip.click();
    await confirm.click();
    await expect.element(page.getByRole('heading', { name: '开户作业排队中' })).toBeVisible();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).not.toBeInTheDocument();
    formalStatus = 'RETRY';
    await page.getByRole('button', { name: '刷新状态' }).click();
    await expect.element(page.getByRole('heading', { name: '等待重试' })).toBeVisible();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).not.toBeInTheDocument();
    formalStatus = 'RUNNING';
    await page.getByRole('button', { name: '刷新状态' }).click();
    await expect.element(page.getByRole('heading', { name: '正在开户' })).toBeVisible();
    formalStatus = 'SUCCEEDED';
    await page.getByRole('button', { name: '刷新状态' }).click();
    await expect.element(page.getByRole('heading', { name: '开户结果' })).toBeVisible();
    expect(calls.find(({ path }) => path.endsWith('/confirmScope'))?.body).toEqual({
      scopeId: 'scope',
      runId: 'reviewed',
    });
    expect(
      calls.filter((call) => call.path.endsWith('/imported-people')).map((call) => call.body),
    ).toContainEqual(expect.objectContaining({ outcome: 'UNPLACED', page: 1, size: 25 }));
    await expect.element(page.getByText('0 人', { exact: true })).toBeVisible();
    await expect.element(page.getByText('25 人', { exact: true })).toBeVisible();
    const skipped = page.getByText('跳过人员', { exact: true }).element().parentElement;
    expect(skipped?.querySelector('dd')?.textContent).toBe('—');
    await page.getByRole('button', { name: '配置登录与同步' }).click();
    expect(settingsPolicy).toBe('policy');
    await page.getByRole('button', { name: '查看开户作业' }).click();
    await expect.element(page.getByText('DIRECTORY_COMPLETED', { exact: true })).toBeVisible();
    const jobHeader = page
      .getByRole('heading', { name: 'formal-job', exact: true })
      .element()
      .closest('header')!;
    expect(jobHeader.querySelector('.ant-tag-success')?.textContent?.trim()).toBe('执行成功');
    await expect.element(page.getByRole('button', { name: '取消运行' })).not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '重试失败运行' })).not.toBeInTheDocument();
    await page.getByRole('button', { name: '关闭', exact: true }).click();
    formalStatus = 'FAILED';
    await page.getByRole('button', { name: '查看开户作业' }).click();
    await expect.element(page.getByText('运行失败', { exact: true })).toBeVisible();
    const failedHeader = page
      .getByRole('heading', { name: 'formal-job', exact: true })
      .element()
      .closest('header')!;
    expect(failedHeader.querySelector('.ant-tag-error')?.textContent?.trim()).toBe('运行失败');
    await expect.element(page.getByRole('button', { name: '重试失败运行' })).not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '取消运行' })).not.toBeInTheDocument();
    await page.getByRole('button', { name: '关闭', exact: true }).click();
    formalStatus = 'RUNNING';
    await page.getByRole('button', { name: '查看开户作业' }).click();
    await expect.element(page.getByRole('button', { name: '取消运行' })).toBeVisible();
    await expect.element(page.getByRole('button', { name: '重试失败运行' })).not.toBeInTheDocument();

    resumingFormal = true;
    drawerSession.value++;
    await expect.element(page.getByRole('heading', { name: '正在开户' })).toBeVisible();
    await expect.element(page.getByRole('button', { name: '修改开户配置' })).not.toBeInTheDocument();
    formalStatus = 'FAILED';
    await page.getByRole('button', { name: '刷新状态' }).click();
    await expect.element(page.getByRole('button', { name: '修改开户配置' })).toBeVisible();
    await expect
      .element(page.getByText('本次开户未完成。请修改或复核开户配置，再生成新预览后确认。'))
      .toBeVisible();

    resumingFormal = false;
    completed = true;
    revision = true;
    previewReceipt = undefined;
    drawerSession.value++;
    await expect.element(confirm).toBeVisible();
    await expect.element(page.getByRole('button', { name: '查看最近开户作业' })).not.toBeInTheDocument();
    await expect.element(page.getByRole('button', { name: '配置登录与同步' })).not.toBeInTheDocument();
    expect(calls.filter((call) => call.path.endsWith('/imported-people')).at(-1)?.body).toEqual(
      expect.objectContaining({ scopeId: 'revision' }),
    );
    await page.getByRole('button', { name: '修改开户配置' }).click();
    await page.getByRole('button', { name: '部 门' }).click();
    const receiving = page.getByRole('combobox', { name: '本地机构 · 直属员工接收部门' });
    await receiving.fill('新建');
    await page.getByText('新建下级部门', { exact: true }).click();
    await page.getByRole('button', { name: '生成开户预览' }).click();
    await expect.element(confirm).toBeVisible();
    expect(calls.find(({ path }) => path.includes('/stage-imported?'))).toMatchObject({
      path: expect.stringContaining('/stage-imported?expectedScopeId=revision'),
      body: expect.objectContaining({ receivingDepartments: { org: 'new-dept' } }),
    });
    expect(calls.filter(({ path }) => path.endsWith('/imported-people')).at(-1)?.body).toMatchObject({
      scopeId: 'replacement',
    });

    edited = false;
    previewReceipt = undefined;
    discardAfterStaging = true;
    drawerSession.value++;
    await expect.element(confirm).toBeVisible();
    await page.getByRole('button', { name: '修改开户配置' }).click();
    await receiving.fill('新建');
    await page.getByText('新建下级部门', { exact: true }).click();
    const optionReads = () => calls.filter(({ path }) => path.endsWith('/imported-options')).length;
    const beforeDiscard = optionReads();
    await page.getByRole('button', { name: '生成开户预览' }).click();
    await expect.poll(optionReads).toBe(beforeDiscard + 1);
    await expect.element(page.getByRole('button', { name: '预览作业详情' })).not.toBeInTheDocument();
    await expect.element(confirm).not.toBeInTheDocument();
  } finally {
    wrapper.unmount();
    configureModulePageEnhancementContributions('job-run-browser-test', []);
  }
});
