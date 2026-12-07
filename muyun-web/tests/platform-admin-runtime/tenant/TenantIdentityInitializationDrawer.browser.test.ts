import { mount } from '@vue/test-utils';
import { defineComponent, h, ref } from 'vue';
import { expect, it } from 'vitest';
import { page } from 'vitest/browser';
import {
  ModuleContextProvider,
  type HttpClient,
  type HttpRequestOptions,
  type ModuleContext,
} from '@muyun/web-core';
import type { PageDescriptor } from '@muyun/web-contracts';
import { UiSidePanelHost, UiThemeProvider } from '@muyun/vue-ui-antdv';
import { RecordDetailDrawer } from '@muyun/platform-components';
import DrawerTitleActions from '@/platform-components/DrawerTitleActions.vue';
import { useModulePageDetailExtensionRuntime } from '@/dynamic-page-runtime/composables/useModulePageDetailExtensionRuntime';
import type { ModulePageDrawerContext } from '@/dynamic-page-runtime/modulePageEnhancements';
import TenantIdentityInitializationDrawer from '@/platform-admin-runtime/tenant/TenantIdentityInitializationDrawer.vue';
import '@/styles.css';
import '@muyun/vue-ui-antdv/styles.css';

it('opens tenant initialization, returns from standard management and recovers from an unsuccessful preview', async () => {
  await page.viewport(1250, 950);
  const requests: HttpRequestOptions[] = [];
  const navigated: PageDescriptor[] = [];
  let hasPosition = false;
  let staged = false;
  let previews = 0;
  let formal = false;
  const targets = {
    organization: [{ id: 'org', title: '演示接收机构' }],
    position: [{ id: 'position', title: '新建演示岗位' }],
    role: [{ id: 'role', title: '演示普通任职角色' }],
  };
  const http: HttpClient = {
    async request(options) {
      requests.push(options);
      const { path } = options;
      const prefix = '/iam.tenant_identity_policy/initialization/tenant-browser';
      const policy = '/iam.tenant_identity_policy/policy-browser';
      if (path === '/iam.position/insert') {
        hasPosition = true;
        return 'position' as never;
      }
      if (path === prefix + '/providers') return [{ id: 'source', title: '演示目录源' }] as never;
      if (path === prefix + '/state')
        return {
          policyId: 'policy-browser',
          initialized: false,
          departments: [{ id: 'pilot', title: '已授权演示部' }],
          scopeId: staged ? 'scope-browser' : undefined,
          jobId: formal ? 'formal-browser' : undefined,
        } as never;
      if (path === prefix + '/targets') {
        const { target } = options.body as { target: keyof typeof targets };
        const records = target !== 'position' || hasPosition ? targets[target] : [];
        return { records, total: records.length } as never;
      }
      if (path === prefix + '/stage') {
        staged = true;
        return 'policy-browser' as never;
      }
      if (path === policy + '/preview') return `preview-browser-${++previews}` as never;
      if (path === policy + '/scopeImpact')
        return (
          previews === 1
            ? {}
            : {
                scopeId: 'scope-browser',
                runId: 'topic-browser',
                statistics: { expectedAccountsCreated: 44, expectedAccountsReused: 0 },
              }
        ) as never;
      if (path === policy + '/confirmScope') {
        formal = true;
        return 'formal-browser' as never;
      }
      if (path === '/platform.module/platform.job_run/view-context')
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
                  fields: [
                    { fieldRef: { fieldName: 'status' }, label: '浏览器验证作业状态', valueType: 'STRING' },
                  ],
                },
              },
            },
          },
        } as never;
      if (path.startsWith('/platform.job_run/actions/'))
        return {
          recordId: path.split('/').at(-1),
          actions: [{ actionCode: 'view', available: true }],
        } as never;
      if (path === '/platform.job_run/view/preview-browser-1')
        return { id: 'preview-browser-1', status: 'FAILED' } as never;
      if (path === '/platform.job_run/view/formal-browser')
        return { id: 'formal-browser', status: 'SUCCEEDED' } as never;
      throw new Error(`Unexpected synthetic request: ${path}`);
    },
  };
  const module = { moduleAlias: 'iam.tenant', http, can: () => true } as unknown as ModuleContext<
    Record<string, unknown>
  >;
  const tenant = { id: 'tenant-browser', enabled: true };
  const Harness = defineComponent({
    setup() {
      const management = ref<PageDescriptor>();
      const drawer = useModulePageDetailExtensionRuntime({
        module,
        scope: () => undefined,
        refreshList: () => {},
        reload: () => {},
        closeDetail: () => {},
      });
      return () =>
        h(UiThemeProvider, {}, () =>
          h(UiSidePanelHost, { style: 'height: 100vh' }, () =>
            h(ModuleContextProvider, { context: module }, () => [
              h('section', { style: management.value ? 'display: none' : undefined }, [
                h(
                  'button',
                  {
                    type: 'button',
                    onClick: () =>
                      drawer.openDrawer(
                        {
                          title: '初始化外部身份',
                          component: defineComponent({
                            props: { context: { type: Object, required: true } },
                            setup:
                              ({ context }) =>
                              () =>
                                h(TenantIdentityInitializationDrawer, {
                                  context: context as ModulePageDrawerContext,
                                  openPage(descriptor: PageDescriptor) {
                                    navigated.push(descriptor);
                                    management.value = descriptor;
                                  },
                                }),
                          }),
                        },
                        tenant,
                      ),
                  },
                  '初始化外部身份',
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
                        h(drawer.drawer.value!.definition.component, {
                          context: drawer.drawer.value!.context,
                        }),
                      operation: () =>
                        drawer.drawer.value?.operation &&
                        h(DrawerTitleActions, { actions: drawer.drawer.value.operation.actions }),
                    },
                  ),
              ]),
              management.value &&
                h('section', [
                  h('h2', management.value.title),
                  h(
                    'button',
                    {
                      type: 'button',
                      onClick: () => {
                        void http.request({
                          method: 'POST',
                          path: '/iam.position/insert',
                          body: { title: targets.position[0]!.title },
                        });
                      },
                    },
                    '保存演示岗位',
                  ),
                  h(
                    'button',
                    {
                      type: 'button',
                      onClick: () => {
                        management.value = undefined;
                      },
                    },
                    '返回租户详情',
                  ),
                ]),
            ]),
          ),
        );
    },
  });
  const wrapper = mount(Harness, {
    attachTo: document.body,
    global: { stubs: { transition: false, 'transition-group': false } },
  });
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  async function chooseReference(index: number, title: string) {
    const input = page.elementLocator(wrapper.findAll('.object-picker-input-control input')[index]!.element);
    await input.dblClick();
    const dialog = page.getByRole('dialog', { name: '选择引用记录' });
    await dialog.getByText(title, { exact: true }).click();
    await dialog.getByRole('button', { name: /确\s*认/ }).click();
    await expect
      .poll(() =>
        Array.from(document.querySelectorAll('.ant-modal-wrap')).every(
          (element) => getComputedStyle(element).display === 'none',
        ),
      )
      .toBe(true);
    await expect.element(input).toHaveValue(title);
  }
  try {
    await button('初始化外部身份').click();
    await expect.element(page.getByText('初始化外部身份', { exact: true }).last()).toBeVisible();
    await page.getByRole('combobox').nth(0).click();
    await page.getByText('演示目录源', { exact: true }).click();
    await page.getByRole('combobox').nth(1).click();
    await page.getByText('已授权演示部', { exact: true }).click();
    await chooseReference(0, '演示接收机构');
    await button('管理岗位').click();
    expect(navigated[0]?.target).toEqual({ moduleAlias: 'iam.position' });
    await button('保存演示岗位').click();
    await button('返回租户详情').click();
    await chooseReference(1, '新建演示岗位');
    await chooseReference(2, '演示普通任职角色');
    await button('预览通讯录').click();
    await button('查看预览作业').click();
    await expect.element(page.getByText('FAILED', { exact: true })).toBeVisible();
    await button('关闭').last().click();
    await button('刷新报告').click();
    await expect.element(button('确认开户')).not.toBeInTheDocument();
    await button('预览通讯录').click();
    await button('刷新报告').click();
    await expect.element(page.getByText('44', { exact: true })).toBeVisible();
    await button('确认开户').click();
    await button('查看作业运行').click();
    await expect.element(page.getByText('SUCCEEDED', { exact: true })).toBeVisible();
    expect(requests.find((item) => item.path.endsWith('/stage'))?.body).toEqual({
      providerId: 'source',
      departmentId: 'pilot',
      organizationId: 'org',
      positionId: 'position',
      roleId: 'role',
    });
    const confirmation = requests.find((item) => item.path.endsWith('/confirmScope'));
    expect(confirmation?.headers).toMatchObject({
      Accept: 'text/plain',
      'X-MuYun-Tenant-Id': 'tenant-browser',
    });
    expect(confirmation?.body).toEqual({ scopeId: 'scope-browser', runId: 'topic-browser' });
    expect(requests.filter((item) => item.path.endsWith('/confirmScope'))).toHaveLength(1);
  } finally {
    wrapper.unmount();
  }
});
