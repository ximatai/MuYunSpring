import { mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import { AppError, type HttpClient, type HttpRequestOptions, type ModuleContext } from '@muyun/web-core';
import { UiSidePanelHost, UiThemeProvider } from '@muyun/vue-ui-antdv';
import { RecordDetailDrawer } from '@muyun/platform-components';
import DrawerTitleActions from '@/platform-components/DrawerTitleActions.vue';
import { useModulePageDetailExtensionRuntime } from '@/dynamic-page-runtime/composables/useModulePageDetailExtensionRuntime';
import type { ModulePageDrawer } from '@/dynamic-page-runtime/modulePageEnhancements';
import { externalIdentityReclaimPageEnhancement } from '@/platform-admin-runtime/federationPageEnhancements';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it('reselects bindings after expiry and reclaims only reviewed, unprotected rows', async () => {
  await page.viewport(1200, 900);
  const requests: HttpRequestOptions[] = [];
  let expired = false;
  const rows = [
    { bindingId: 'first', userId: 'u1', decision: 'EXCEPTION_REQUIRED', reason: 'LAST_SIGN_IN_METHOD' },
    { bindingId: 'second', userId: 'u2', decision: 'PROTECTED', reason: 'BUSINESS_REFERENCE' },
  ];
  const review = {
    id: 'review',
    providerId: 'source-b',
    reason: '演示回收原因',
    expiresAt: '2100-01-01T00:00:00.000Z',
    canAbandon: true,
    rows,
  };
  const http: HttpClient = {
    async request(options) {
      requests.push(options);
      const { path, query } = options;
      if (path.endsWith('/candidates') && !query?.providerId)
        return {
          sources: [
            { id: 'source-a', title: '上一个身份源' },
            { id: 'source-b', title: '当前身份源' },
          ],
          recent: [],
        } as never;
      if (path.endsWith('/candidates'))
        return {
          records:
            query?.providerId === 'source-a'
              ? [{ id: 'previous', version: 1, title: '旧选项', externalUserId: '上一来源绑定' }]
              : [
                  { id: 'first', version: expired ? 5 : 3, title: '待回收', externalUserId: '当前绑定一' },
                  { id: 'second', version: 4, title: '业务保护', externalUserId: '当前绑定二' },
                ],
          total: 2,
        } as never;
      if (path.endsWith('/preview')) return { ...review, id: expired ? 'new-review' : 'review' } as never;
      if (path.endsWith('/review/confirmWithAbandonment')) {
        expired = true;
        throw new AppError('Preview expired', { status: 410 });
      }
      if (path.endsWith('/new-review/confirmWithAbandonment')) return 'reclaim-job' as never;
      if (path.endsWith('/new-review'))
        return {
          ...review,
          jobRunId: 'reclaim-job',
          rows: [
            { ...rows[0], outcome: 'RECLAIMED' },
            { ...rows[1], outcome: 'PROTECTED' },
          ],
        } as never;
      throw new Error(`Unexpected synthetic request: ${path}`);
    },
  };
  const module = { moduleAlias: 'iam.external_identity', http, can: () => true } as unknown as ModuleContext<
    Record<string, unknown>
  >;
  const action = externalIdentityReclaimPageEnhancement.list!.actions![0]!;
  const Harness = defineComponent({
    setup() {
      const drawer = useModulePageDetailExtensionRuntime({
        module,
        scope: () => undefined,
        refreshList: () => {},
        reload: () => {},
        closeDetail: () => {},
      });
      return () =>
        h(UiThemeProvider, {}, () =>
          h(UiSidePanelHost, { style: 'height: 100vh' }, () => [
            h(
              'button',
              {
                onClick: () =>
                  action.run({
                    module,
                    openDrawer: (definition: ModulePageDrawer) => drawer.openDrawer(definition),
                  } as never),
              },
              action.title,
            ),
            drawer.drawer.value &&
              h(
                RecordDetailDrawer,
                {
                  open: drawer.drawerOpen.value,
                  title: drawer.drawer.value.definition.title,
                  renderMode: 'inline',
                  width: 'wide',
                },
                {
                  default: () =>
                    h(drawer.drawer.value!.definition.component, { context: drawer.drawer.value!.context }),
                  operation: () =>
                    drawer.drawer.value?.operation &&
                    h(DrawerTitleActions, { actions: drawer.drawer.value.operation.actions }),
                },
              ),
          ]),
        );
    },
  });
  const wrapper = mount(Harness, { attachTo: document.body });
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  async function source(title: string) {
    await page.elementLocator(wrapper.get('.ant-select-selector').element).click();
    await page.getByText(title, { exact: true }).last().click();
  }
  try {
    await button('批量回收绑定').click();
    await source('上一个身份源');
    await page.getByRole('checkbox', { name: '上一来源绑定' }).click();
    await source('当前身份源');
    await expect.element(page.getByText('已选绑定 0', { exact: true })).toBeVisible();
    await page.getByRole('checkbox', { name: '当前绑定一' }).click();
    await page.getByRole('checkbox', { name: '当前绑定二' }).click();
    await page.getByRole('textbox').fill('演示回收原因');
    await button('预览回收').click();
    await expect.element(page.getByText('存在业务引用', { exact: true })).toBeVisible();
    await expect.element(button('确认回收')).toBeDisabled();
    await page.getByRole('checkbox', { name: '已核实并批准' }).click();
    await button('确认回收').click();
    await expect.element(page.getByText('此回收预览已过期或不可用。请重新选择绑定并预览。')).toBeVisible();
    await expect.element(page.getByText('已选绑定 0', { exact: true })).toBeVisible();
    await expect.element(button('预览回收')).toBeDisabled();
    await page.getByRole('checkbox', { name: '当前绑定一' }).click();
    await page.getByRole('checkbox', { name: '当前绑定二' }).click();
    await button('预览回收').click();
    await expect.element(button('确认回收')).toBeDisabled();
    await page.getByRole('checkbox', { name: '已核实并批准' }).click();
    await button('确认回收').click();
    await expect.element(page.getByText(/回收作业已提交.*reclaim-job/)).toBeVisible();
    await button('刷新结果').click();
    await expect.element(page.getByText('已回收', { exact: true })).toBeVisible();
    await expect.element(page.getByText('保护跳过', { exact: true })).toBeVisible();
    expect(requests.find((item) => item.path.endsWith('/preview'))?.body).toEqual({
      providerId: 'source-b',
      reason: '演示回收原因',
      bindings: [
        { id: 'first', version: 3 },
        { id: 'second', version: 4 },
      ],
    });
    expect(requests.filter((item) => item.path.endsWith('/preview')).at(-1)?.body).toMatchObject({
      bindings: [
        { id: 'first', version: 5 },
        { id: 'second', version: 4 },
      ],
    });
    expect(requests.find((item) => item.path.endsWith('/new-review/confirmWithAbandonment'))).toMatchObject({
      headers: { Accept: 'text/plain' },
      body: { abandonBindingIds: ['first'] },
    });
  } finally {
    wrapper.unmount();
  }
});
