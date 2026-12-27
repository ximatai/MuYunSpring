import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h, KeepAlive, ref, shallowRef } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import { provideModuleContextConfig, provideLanguageContext, createLanguageContext } from '@muyun/web-core';
import { UiInput, UiRadioGroup, UiSelect } from '@muyun/vue-ui-antdv';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import PermissionQueryView from '@/views/PermissionQueryView.vue';
import { providePageDescriptor } from '@/app/pageRouteContext';
import { permissionQueryWorkspaceView } from '@/views/permissionQueryWorkspaceView';
import { withPageInstanceKey } from '@/platform-workbench/menuNavigation';
import PermissionDiagnosis from '@/views/PermissionDiagnosis.vue';
import RoleTenantPicker from '@/views/RoleTenantPicker.vue';
import {
  createWorkbenchRecordNavigation,
  provideWorkbenchNavigation,
  createWorkspaceViewDescriptor,
  type WorkbenchNavigation,
} from '@/platform-workbench';
import { ReferencePicker, type ListRecordPickerProvider } from '@/platform-components';
import { roleHttp, overview, explanation } from './roleFixtures';

const cleanup: (() => void)[] = [];
afterEach(() => {
  cleanup.splice(0).forEach((f) => f());
  document.body.replaceChildren();
});
async function setup(
  system = false,
  initial: { userId?: string; tenantId?: string; moduleAlias?: string; actionCode?: string } = {
    userId: 'user1',
    tenantId: 'tenant1',
  },
  handle?: Parameters<typeof roleHttp>[0],
  records?: WorkbenchNavigation['records'],
) {
  const { http, requests } = roleHttp(handle);
  const props = ref(initial);
  const setTitle = vi.fn();
  const requestPage = () =>
    props.value.userId
      ? withPageInstanceKey(
          createWorkspaceViewDescriptor(
            permissionQueryWorkspaceView,
            { ...props.value, userId: props.value.userId },
            'tab',
          ),
          'inspection',
        )
      : undefined;
  const page = shallowRef(requestPage());
  function reopen() {
    page.value = requestPage();
  }
  const visible = ref(true);
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  const principal = ref({ userId: 'admin', system, tenantId: system ? undefined : 'tenant1' });
  const session = ref(Symbol());
  const wrapper = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ http });
        providePageDescriptor(() => page.value);
        provideWorkbenchNavigation({ records, setTabName: setTitle } as unknown as WorkbenchNavigation);
        provideLanguageContext(language);
        provideCurrentUserContext(principal, session);
        return () => h(KeepAlive, () => (visible.value ? h(PermissionQueryView, props.value) : null));
      },
    }),
    { attachTo: document.body, global: { stubs: { RoleTenantPicker: true } } },
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  return { wrapper, requests, language, props, visible, principal, session, setTitle, reopen };
}

it('opens a person in the active tenant and inspects an action without executing it', async () => {
  const { wrapper, requests, language } = await setup();
  expect(wrapper.text()).toContain('华东销售组');
  expect(requests[0]?.path).toBe('/iam.permission_query/overview/user1');
  expect(wrapper.get('.source').text()).toContain('华东分公司 / 销售部 / 客户经理');
  expect(requests[0]?.headers?.['X-MuYun-Tenant-Id']).toBeUndefined();
  await wrapper
    .findAll('.entry')
    .find((row) => row.text().includes('查看'))!
    .get('button')
    .trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('通过角色获得此动作');
  expect(wrapper.text()).toContain('未指定记录');
  expect(wrapper.text()).toContain('本部门 · 默认');
  expect(wrapper.get('.evidence').text()).toContain('华东分公司 / 销售部 / 客户经理');
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', ' record-5 ');
  await flushPromises();
  expect(wrapper.text()).not.toContain('通过角色获得此动作');
  await wrapper.get('.fields button').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('命中记录');
  expect(requests.at(-1)).toMatchObject({
    path: '/iam.role/permissions/explain',
    body: { userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view', recordId: 'record-5' },
  });
  expect(requests.some((r) => r.path.startsWith('/sales.'))).toBe(false);
  language.setLanguage('en');
  await flushPromises();
  expect(wrapper.text()).not.toContain('功能权限通过');
  expect(wrapper.find('.evidence').exists()).toBe(true);
});
it('distinguishes filtered grants and implicit administrator access from an empty role', async () => {
  const model = overview();
  model.tenantAdministrator = true;
  model.roles.push({ id: 'admin', roleKind: 'standard', title: '租户管理员', defaults: {}, actions: [] });
  model.sources.push({ roleId: 'admin', sourceType: 'account', sourceId: 'user1' });
  const { wrapper } = await setup(false, { userId: 'user1' }, (req) =>
    req.path.endsWith('/overview/user1') ? model : undefined,
  );
  expect(wrapper.get('.admin').text()).toContain('管理员身份');
  expect(wrapper.get('.role-overview').text()).toContain('暂无可显示的角色授权');
  expect(wrapper.get('.role-overview').text()).not.toContain('0 项授权');
  const total = wrapper.findAll('.entry').length;
  wrapper.getComponent(UiInput).vm.$emit('update:value', '查看');
  await flushPromises();
  const matches = wrapper.findAll('.entry').length;
  expect(matches).toBeGreaterThan(0);
  expect(matches).toBeLessThan(total);
  expect(wrapper.get('.role-overview summary').text()).toContain(`共 ${total} 项授权，匹配 ${matches} 项`);
});
it('never contacts a tenant-scoped API before system tenant selection and clears prior results on tenant changes', async () => {
  const { wrapper, requests, props } = await setup(true, { userId: 'user1' });
  expect(requests).toEqual([]);
  wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', 'tenant2');
  await flushPromises();
  expect(requests.map((r) => r.path)).toEqual(['/iam.permission_query/accounts']);
  expect(requests[0]?.headers?.['X-MuYun-Tenant-Id']).toEqual('tenant2');
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user1');
  await flushPromises();
  expect(wrapper.text()).toContain('销售负责人');
  props.value = { tenantId: 'tenant3', userId: 'user2' };
  await flushPromises();
  expect(requests.at(-1)?.headers?.['X-MuYun-Tenant-Id']).toEqual('tenant3');
  expect(wrapper.text()).not.toContain('销售负责人');
  expect(wrapper.text()).toContain('没有生效的角色分配');
  wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', undefined);
  await flushPromises();
  expect(wrapper.find('.overview').exists()).toBe(false);
});
it('ignores late account and record responses, and shows a denial without leaking the previous details', async () => {
  let releaseOverview!: (value: ReturnType<typeof overview>) => void;
  let releaseDiagnosis!: (value: ReturnType<typeof explanation>) => void;
  const replies = [new Promise<ReturnType<typeof overview>>((resolve) => (releaseOverview = resolve))];
  const diagnoses = [new Promise<ReturnType<typeof explanation>>((resolve) => (releaseDiagnosis = resolve))];
  const { wrapper } = await setup(false, {}, (req) => {
    if (req.path.endsWith('/overview/user1')) return replies.shift();
    if (req.path.endsWith('/explain'))
      return (
        diagnoses.shift() ?? {
          ...explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' }),
          decision: 'ACTION_DENIED',
          actionAllowed: false,
          actionRoleIds: [],
          scopes: [],
          recordResult: 'ACTION_DENIED',
        }
      );
  });
  const account = wrapper.getComponent(UiSelect);
  account.vm.$emit('update:value', 'user1');
  await flushPromises();
  account.vm.$emit('update:value', 'user2');
  await flushPromises();
  releaseOverview(overview('user1'));
  await flushPromises();
  expect(wrapper.text()).toContain('没有生效的角色分配');
  account.vm.$emit('update:value', 'user1');
  await flushPromises();
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'new');
  await flushPromises();
  await wrapper.get('.fields button').trigger('click');
  await flushPromises();
  releaseDiagnosis(
    explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view', recordId: 'old' }),
  );
  await flushPromises();
  expect(wrapper.text()).toContain('未获得「查看」权限');
  expect(wrapper.text()).toContain('未检查记录');
  expect(wrapper.find('.evidence').exists()).toBe(false);
});

it('rechecks the last submitted action for the original account and discards stale evidence', async () => {
  let revoked = false;
  const { wrapper, visible, requests } = await setup(false, { userId: 'user1' }, (req) => {
    if (revoked && req.path.endsWith('/overview/user1')) return { ...overview('user2'), userId: 'user1' };
    if (revoked && req.path.endsWith('/explain'))
      return {
        ...explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' }),
        actionAllowed: false,
        decision: 'ACTION_DENIED',
        actionRoleIds: [],
        roles: [],
        scopes: [],
        recordResult: 'ACTION_DENIED',
      };
  });
  expect(requests.filter((r) => r.path.endsWith('/overview/user1'))).toHaveLength(1);
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('功能权限通过');
  visible.value = false;
  await flushPromises();
  revoked = true;
  visible.value = true;
  await flushPromises();
  expect(requests.filter((r) => r.path.endsWith('/explain'))).toHaveLength(2);
  expect(wrapper.text()).toContain('未获得「查看」权限');
  expect(wrapper.text()).not.toContain('功能权限通过');
  expect(wrapper.text()).not.toContain('销售负责人');
  await wrapper.get('nav button').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('没有生效的角色分配');
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user2');
  await flushPromises();
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(requests.filter((r) => r.path.includes('/overview/')).at(-1)?.path).toBe(
    '/iam.permission_query/overview/user1',
  );
  expect(wrapper.getComponent(UiSelect).props('value')).toBe('user1');
});

it('refreshes a free lookup for its selected account and clears old permissions if the reload fails', async () => {
  let fail = false;
  const { wrapper, visible, requests } = await setup(false, {}, (req) => {
    if (fail && req.path.endsWith('/overview/user1')) return Promise.reject(new Error('unavailable'));
  });
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user1');
  await flushPromises();
  expect(wrapper.text()).toContain('销售负责人');
  visible.value = false;
  await flushPromises();
  fail = true;
  visible.value = true;
  await flushPromises();
  expect(wrapper.text()).not.toContain('销售负责人');
  expect(wrapper.text()).toContain('查询不可用');
  expect(requests.filter((r) => r.path.endsWith('/overview/user1'))).toHaveLength(2);
});

it('restores the tenant of a person tab even after inspecting another tenant', async () => {
  const { wrapper, visible, requests } = await setup(true);
  wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', 'tenant2');
  await flushPromises();
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user2');
  await flushPromises();
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(requests.filter((r) => r.path.includes('/overview/')).at(-1)).toMatchObject({
    path: '/iam.permission_query/overview/user1',
    headers: { 'X-MuYun-Tenant-Id': 'tenant1' },
  });
  expect(wrapper.text()).toContain('销售负责人');
});

it('keeps ownership labels consistent in sources, configured grants and a diagnosis', async () => {
  const data = overview();
  const sameName = { ...data.roles[0]!, id: 'other' };
  data.roles.push(sameName);
  data.sources.push({ ...data.sources[0]!, roleId: 'other' });
  data.roleOrigins = {
    sales: {
      ownerScopeType: 'organization',
      assignmentType: 'employment',
      organizationTitle: '营业部',
      organizationCode: 'EAST',
    },
    other: {
      ownerScopeType: 'organization',
      assignmentType: 'employment',
      organizationTitle: '营业部',
      organizationCode: 'WEST',
    },
  };
  const { wrapper } = await setup(false, { userId: 'user1' }, (req) =>
    req.path.endsWith('/overview/user1') ? data : undefined,
  );
  expect(wrapper.findAll('.source').map((r) => r.text())).toEqual([
    expect.stringContaining('EAST'),
    expect.stringContaining('WEST'),
  ]);
  expect(wrapper.findAll('summary').map((r) => r.text())).toEqual([
    expect.stringContaining('EAST'),
    expect.stringContaining('WEST'),
  ]);
  await wrapper
    .findAll('.entry')
    .find((row) => row.text().includes('查看'))!
    .get('button')
    .trigger('click');
  await flushPromises();
  expect(wrapper.get('.evidence').text()).toContain('营业部 · EAST');
  expect(wrapper.get('.evidence').text()).not.toContain('WEST');
});

it('offers a direct check for an ungranted action on a known module without treating a search as a decision', async () => {
  const data = overview();
  data.roles[0]!.actions = data.roles[0]!.actions.filter((a) => a.moduleAlias === 'sales.m0');
  const { wrapper, requests } = await setup(false, { userId: 'user1' }, (req) => {
    if (req.path.endsWith('/overview/user1')) return data;
    if (req.path.endsWith('/explain'))
      return {
        ...explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'export' }),
        actionAllowed: false,
        decision: 'ACTION_DENIED',
        actionRoleIds: [],
      };
  });
  wrapper.getComponent(UiInput).vm.$emit('update:value', '导出');
  await flushPromises();
  expect(wrapper.get('.no-results').text()).toContain('诊断「销售管理 / 客户管理 · 导出」');
  expect(requests.some((r) => r.path.endsWith('/explain'))).toBe(false);
  await wrapper.get('.no-results button').trigger('click');
  await flushPromises();
  expect(requests.at(-1)?.body).toMatchObject({
    moduleAlias: 'sales.m0',
    actionCode: 'export',
    userId: 'user1',
  });
  expect(wrapper.get('.diagnosis.denied strong').text()).toBe('未获得「导出」权限');
  expect(wrapper.get('.diagnosis.denied').text()).toContain('查看和导出分别授权');
});
it('resets the previous record and diagnostic verdict when a search leads to a manual check', async () => {
  const { wrapper, requests } = await setup();
  await wrapper
    .findAll('.entry')
    .find((el) => el.text().includes('编辑'))!
    .get('button')
    .trigger('click');
  await flushPromises();
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'contract-1');
  await flushPromises();
  await wrapper.get('.fields button').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('这条记录在可访问范围内');
  await wrapper.get('nav button').trigger('click');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', '导出');
  await flushPromises();
  await wrapper.get('.no-results button').trigger('click');
  await flushPromises();
  expect(wrapper.get('.fields button').attributes('disabled')).toBeDefined();
  expect(wrapper.find('[aria-live="polite"] .diagnosis').exists()).toBe(false);
  expect(wrapper.getComponent(UiInput).props('value')).toBe('');
  expect(requests.filter((r) => r.path.endsWith('/explain'))).toHaveLength(2);
});

it.each([
  [true, false, '查看范围已匹配，导出范围未匹配。'],
  [false, true, '导出范围已匹配，查看范围未匹配。'],
  [false, false, undefined],
  [true, undefined, undefined],
  [true, 'invalid', '查看范围已匹配，导出没有可用的数据范围。'],
  [true, 'organization', '查看范围已匹配，导出没有可用的数据范围。'],
] as const)(
  'prioritizes the record verdict when view matches %s and export matches %s',
  async (view, exported, hint) => {
    const data = overview();
    const action = data.actions.find((a) => a.actionCode === 'export')!;
    data.roles[0]!.actions = [{ ...action, granted: true, dataScopePolicy: 'roleDefault' }];
    const { wrapper } = await setup(false, { userId: 'user1' }, (req) => {
      if (req.path.endsWith('/overview/user1')) return data;
      if (req.path.endsWith('/explain') && (req.body as { recordId?: string }).recordId)
        return {
          ...explanation({ userId: 'user1', moduleAlias: action.moduleAlias, actionCode: 'export' }),
          recordResult: 'OUTSIDE_SCOPE_OR_MISSING',
          scopes: [
            { actionCode: 'view', contributes: true, matched: false },
            { actionCode: 'view', contributes: true, matched: view },
            ...(exported === 'invalid' || exported === 'organization'
              ? [
                  {
                    actionCode: 'export',
                    contributes: false,
                    matched: false,
                    issue: exported === 'invalid' ? 'NO_SCOPE' : 'ORGANIZATION_UNAVAILABLE',
                  },
                ]
              : [
                  { actionCode: 'export', contributes: true, matched: exported },
                  { actionCode: 'export', contributes: false, matched: true },
                ]),
          ],
        };
    });
    await wrapper.get('.entry button').trigger('click');
    await flushPromises();
    expect(wrapper.get('.diagnosis strong').text()).toBe('功能权限通过');
    wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
    await flushPromises();
    wrapper.getComponent(UiInput).vm.$emit('update:value', 'contract-2');
    await flushPromises();
    await wrapper.get('.fields button').trigger('click');
    await flushPromises();
    const verdict = wrapper.get('.diagnosis.denied');
    expect(verdict.get('strong').text()).toBe(hint ?? '这条记录不在可访问范围内，或记录不存在。');
    if (exported === 'organization') expect(wrapper.text()).toContain('无法确定这条授权的有效归属机构');
    if (hint) expect(verdict.text()).not.toContain('记录不存在');
    expect(verdict.text()).not.toContain('功能权限通过');
    if (hint) expect(verdict.text()).toContain(hint);
    else expect(verdict.text()).not.toContain('范围已匹配');
  },
);

it('matches granted actions by code and ignores an old response after a manual restart', async () => {
  let resolve!: (value: ReturnType<typeof explanation>) => void;
  const pending = new Promise<ReturnType<typeof explanation>>((done) => (resolve = done));
  const { wrapper } = await setup(false, { userId: 'user1' }, (req) =>
    req.path.endsWith('/explain') ? pending : undefined,
  );
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'VIEW');
  await flushPromises();
  expect(wrapper.get('.entry').text()).toContain('查看');
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  await wrapper.get('nav button').trigger('click');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'export');
  await flushPromises();
  await wrapper.get('.no-results button').trigger('click');
  await flushPromises();
  resolve(explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' }));
  await flushPromises();
  expect(wrapper.text()).not.toContain('功能权限通过');
  expect(wrapper.get('.fields button').attributes('disabled')).toBeDefined();
});

it('resolves a direct account only from its authorized overview and drops an old tenant page', async () => {
  let release!: (page: unknown) => void;
  const oldPage = new Promise((resolve) => {
    release = resolve;
  });
  const { wrapper, requests } = await setup(true, { tenantId: 'tenant1', userId: 'user1' }, (req) => {
    if (!req.path.endsWith('/accounts')) return;
    if (req.headers?.['X-MuYun-Tenant-Id'] === 'tenant1') return oldPage;
    return { records: [{ id: 'user2', username: 'same-team' }], total: 1 };
  });
  const options = () => wrapper.getComponent(UiSelect).props('options');
  expect(options()).toEqual([expect.objectContaining({ value: 'user1', label: 'zsan' })]);
  await wrapper.getComponent(RoleTenantPicker).vm.$emit('update:value', 'tenant2');
  await flushPromises();
  release({ records: [{ id: 'old', username: 'expired' }], total: 1 });
  await flushPromises();
  expect(options()).toEqual([expect.objectContaining({ value: 'user2', label: 'same-team' })]);
  expect(requests.every(({ path }) => path.startsWith('/iam.permission_query/'))).toBe(true);
  expect(wrapper.text()).not.toContain('销售负责人');
});

it('invalidates account labels and late decisions when a retained lookup crosses sessions or tenants', async () => {
  let complete!: (value: ReturnType<typeof explanation>) => void;
  const pending = new Promise((resolve) => {
    complete = resolve;
  });
  const { wrapper, principal, session, requests } = await setup(false, {}, (req) =>
    req.path.endsWith('/explain') ? pending : undefined,
  );
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user1');
  await flushPromises();
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  principal.value.tenantId = 'tenant2';
  await flushPromises();
  complete(explanation({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' }));
  await flushPromises();
  expect(wrapper.getComponent(UiSelect).props('value')).toBeUndefined();
  expect(wrapper.find('.diagnosis').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('销售负责人');
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'user2');
  await flushPromises();
  expect(wrapper.getComponent(UiSelect).props('value')).toBe('user2');
  session.value = Symbol();
  await flushPromises();
  expect(wrapper.getComponent(UiSelect).props('value')).toBeUndefined();
  expect(requests.filter((r) => r.path.endsWith('/accounts'))).toHaveLength(3);
  expect(requests.filter((r) => r.path.includes('/overview/'))).toHaveLength(2);
});

it('reads a workbench record link locally, clears a previous action on module change, and validates before Enter', async () => {
  const { wrapper, requests } = await setup();
  expect(
    wrapper.findAll('.role-overview .module > strong').filter((node) => node.text() === '客户管理'),
  ).toHaveLength(1);
  await wrapper
    .findAll('.entry')
    .find((entry) => entry.text().includes('查看'))!
    .get('button')
    .trigger('click');
  await flushPromises();
  const fields = wrapper.get('.fields');
  const input = fields.getComponent(UiInput);
  const update = async (text: string) => {
    input.vm.$emit('update:value', text);
    await flushPromises();
  };
  const before = requests.length;
  for (const invalid of [
    '同部门合同',
    'https://other.invalid/sales/m0?mode=detail&recordId=a',
    '/sales/m0?mode=detail&recordId=x&tenantId=other',
    '/sales/m0?mode=LIST&recordId=123',
    '/sales/m0?mode=detail&recordId=1&recordId=2',
    '/admin/unknown?mode=detail&recordId=123',
  ]) {
    await update(invalid);
    const alert = wrapper.get('[role=alert]');
    expect(alert.text()).toContain('标准记录详情链接');
    expect(alert.text()).toContain('记录 ID');
    expect(alert.text()).not.toContain('搜索记录');
    expect(alert.attributes('id')).toBeTruthy();
    expect(input.get('input').attributes('aria-describedby')).toBe(alert.attributes('id'));
    expect(fields.get('button').attributes('disabled')).toBeDefined();
    await input.get('input').trigger('keydown', { key: 'Enter' });
    expect(requests).toHaveLength(before);
  }
  await update(window.location.origin + '/sales/m0?mode=detail&recordId=A%2B1');
  expect(input.props('value')).toContain('recordId=A%2B1');
  expect(input.get('input').attributes('aria-describedby')).toBeUndefined();
  expect(requests).toHaveLength(before);
  await input.get('input').trigger('keydown', { key: 'Enter' });
  await flushPromises();
  expect(requests.at(-1)?.body).toEqual({
    userId: 'user1',
    moduleAlias: 'sales.m0',
    actionCode: 'view',
    recordId: 'A+1',
  });
  expect(wrapper.text()).toContain('命中记录');
  expect(wrapper.text()).not.toContain('参与计算');
  await update('/sales/m1?mode=detail&recordId=A');
  const [selectedModule, selectedAction] = fields.findAllComponents(UiSelect);
  expect(selectedModule!.props('value')).toBe('sales.m1');
  expect(selectedAction!.props('value')).toBeUndefined();
  expect(input.props('value')).toContain('recordId=A');
  expect(fields.get('button').attributes('disabled')).toBeDefined();
  expect(wrapper.text()).not.toContain('命中记录');
  expect(requests).toHaveLength(before + 1);
});

it('disambiguates duplicate module titles for grouped actions, diagnosis and assistive labels', async () => {
  const data = overview();
  const [one, two, three] = data.modules;
  two!.title = one!.title;
  three!.title = one!.title;
  three!.applicationTitle = '财务管理';
  const { wrapper } = await setup(false, { userId: 'user1' }, (req) =>
    req.path.includes('/overview/') ? data : undefined,
  );
  const names = wrapper.findAll('.role-overview .module > strong').map((m) => m.text());
  expect(names).toEqual([
    '销售管理 / 客户管理 · sales.m0',
    '销售管理 / 客户管理 · sales.m1',
    '财务管理 / 客户管理',
    '客户跟进',
  ]);
  const link = wrapper.get('.entry button');
  expect(link.attributes('aria-label')).toBe('诊断 · 销售管理 / 客户管理 · sales.m0 · 菜单访问');
  await link.trigger('click');
  await flushPromises();
  expect(wrapper.get('.fields').getComponent(UiSelect).props('options')[0].label).toBe(
    '销售管理 / 客户管理 · sales.m0',
  );
});

it('requires an explicit ID mode for opaque IDs, and never sends a record name as an ID in link mode', async () => {
  const { wrapper, requests } = await setup();
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  const input = wrapper.getComponent(UiInput);
  const before = requests.length;
  input.vm.$emit('update:value', '合同中文主键');
  await flushPromises();
  await input.get('input').trigger('keydown', { key: 'Enter' });
  expect(requests).toHaveLength(before);
  expect(wrapper.getComponent(UiRadioGroup).props('options')).toHaveLength(2);
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  expect(input.props('value')).toBe('');
  input.vm.$emit('update:value', '合同中文主键');
  await flushPromises();
  await input.get('input').trigger('keydown', { key: 'Enter' });
  expect(requests.at(-1)?.body).toMatchObject({ recordId: '合同中文主键' });
});

it.each([true, false])(
  'only searches the operator’s visible standard module list on demand (authorized %s)',
  async (allowed) => {
    const records = createWorkbenchRecordNavigation(
      () => [
        {
          record: {
            id: 'list',
            schemeId: 'default',
            title: '客户管理',
            moduleAlias: 'sales.m0',
            entryType: 'module',
            openMode: 'tab',
          },
          children: [],
        },
      ],
      () => ({}),
    );
    let accessible = true;
    let fail = false;
    let finishEarlierSearch!: (result: unknown) => void;
    const earlierSearch = new Promise((resolve) => {
      finishEarlierSearch = resolve;
    });
    const { wrapper, requests, session, visible, language } = await setup(
      true,
      { userId: 'user1', tenantId: 'tenant1' },
      (req) => {
        if (req.path === '/platform.menu/list/entry')
          return {
            entry: {
              menuId: 'list',
              moduleAlias: 'sales.m0',
              pageMode: 'LIST',
              defaultUiConfigId: 'published-list',
            },
          };
        if (req.path === '/sales.m0/query/schema')
          return { quickSearch: { enabled: true, fields: ['title'] }, externalCriteria: [] };
        if (req.path.startsWith('/platform.module/sales.m0/'))
          return {
            moduleAlias: 'sales.m0',
            abilities: ['crud'],
            actions: ['query', 'view'].map((actionCode) => ({ actionCode, authorized: allowed })),
          };
        if (
          req.path === '/sales.m0/query' &&
          (req.body as { quickSearch?: string }).quickSearch === '早先搜索'
        )
          return earlierSearch;
        if (req.path === '/sales.m0/query' && fail) return Promise.reject(new Error('list unavailable'));
        if (req.path === '/sales.m0/query')
          return accessible
            ? { records: [{ id: 'contract', title: '同部门合同', enabled: false }], total: 1 }
            : { records: [{ id: 'other', title: '无关合同' }], total: 1 };
      },
      records,
    );
    await wrapper.get('.entry button').trigger('click');
    await flushPromises();
    expect(requests.some((r) => r.path.includes('/sales.m0'))).toBe(false);
    const radio = wrapper.getComponent(UiRadioGroup);
    expect(radio.props('options')).toHaveLength(3);
    const link = wrapper.get('.record-field').getComponent(UiInput);
    link.vm.$emit('update:value', '同部门合同');
    await flushPromises();
    const error = wrapper.get('.fields [role=alert]');
    expect(error.text()).toContain('搜索记录');
    expect(error.text()).not.toContain('记录 ID');
    language.setLanguage('en');
    await flushPromises();
    expect(error.text()).toContain('choose Search.');
    expect(error.text()).not.toContain('{method}');
    language.setLanguage('zh-CN');
    await flushPromises();
    expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
    expect(requests.some((r) => r.path.includes('/sales.m0'))).toBe(false);
    radio.vm.$emit('update:value', 'lookup');
    await flushPromises();
    expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
    if (allowed) {
      const picker = wrapper.get('.record-field').getComponent(ReferencePicker);
      const dropdown = picker.getComponent(UiSelect);
      const source = picker.props('provider') as ListRecordPickerProvider;
      const late = source.searchPage({
        keyword: '早先搜索',
        pageNum: 3,
        pageSize: 20,
        scope: { selections: [] },
      });
      dropdown.vm.$emit('search', '同部门');
      await vi.waitFor(() =>
        expect(
          requests.some(
            (r) =>
              r.path === '/sales.m0/query' && (r.body as { quickSearch?: string }).quickSearch === '同部门',
          ),
        ).toBe(true),
      );
      await flushPromises();
      const listRequest = requests.filter((r) => r.path === '/sales.m0/query').at(-1);
      expect(listRequest?.body).toMatchObject({
        quickSearch: '同部门',
        quickSearchFields: ['title'],
        uiConfigId: 'published-list',
      });
      expect(listRequest?.headers?.['X-MuYun-Menu-Id']).toBe('list');
      expect(dropdown.props('options')).toEqual([
        expect.objectContaining({ value: 'contract', label: '同部门合同', disabled: false }),
      ]);
      expect(listRequest?.headers?.['X-MuYun-Tenant-Id']).toBe('tenant1');
      finishEarlierSearch({ records: [{ id: 'contract', title: '旧快照' }], total: 50 });
      await late;
      expect(source.selectionOf('contract')?.page.keyword).toBe('同部门');
      dropdown.vm.$emit('update:value', 'contract');
      await flushPromises();
      await wrapper.get('.fields > button').trigger('click');
      await flushPromises();
      expect(requests.at(-1)?.body).toMatchObject({ userId: 'user1', recordId: 'contract' });
      await wrapper.get('nav button').trigger('click');
      await flushPromises();
      await wrapper.findAll('nav button')[1]!.trigger('click');
      await flushPromises();
      const selected = () =>
        wrapper.get('.record-field').getComponent(ReferencePicker).getComponent(UiSelect);
      const checks = () =>
        requests.filter(
          (req) =>
            req.path.endsWith('/explain') && (req.body as { recordId?: string }).recordId === 'contract',
        );
      expect(selected().props('value')).toBe('contract');
      expect(checks()).toHaveLength(2);
      const replay = requests.filter(
        (req) =>
          req.path === '/sales.m0/query' && (req.body as { quickSearch?: string }).quickSearch === '同部门',
      );
      expect(replay).toHaveLength(2);
      const restore = replay[1];
      expect(restore?.body).toEqual(listRequest?.body);
      expect(restore?.body).not.toHaveProperty('conditions');
      expect(restore?.headers).toMatchObject({ 'X-MuYun-Menu-Id': 'list', 'X-MuYun-Tenant-Id': 'tenant1' });
      visible.value = false;
      await flushPromises();
      visible.value = true;
      await flushPromises();
      expect(selected().props('options')).toContainEqual(
        expect.objectContaining({ value: 'contract', label: '同部门合同' }),
      );
      expect(checks()).toHaveLength(3);
      await wrapper.get('header > button').trigger('click');
      await flushPromises();
      expect(checks()).toHaveLength(4);
      expect(
        requests.filter(
          (req) =>
            req.path === '/sales.m0/query' && (req.body as { quickSearch?: string }).quickSearch === '同部门',
        ),
      ).toHaveLength(4);
      visible.value = false;
      await flushPromises();
      accessible = false;
      visible.value = true;
      await flushPromises();
      expect(selected().props('options')).not.toContainEqual(
        expect.objectContaining({ label: '同部门合同' }),
      );
      expect(checks()).toHaveLength(4);
      expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
      expect(wrapper.find('.diagnosis [aria-live]').exists()).toBe(false);
      expect(selected().props('placeholder')).toContain('重新选择');
      selected().vm.$emit('update:value', 'other');
      await flushPromises();
      await wrapper.get('.fields > button').trigger('click');
      await flushPromises();
      const explained = () => requests.filter((req) => req.path.endsWith('/explain'));
      expect(explained().at(-1)?.body).toMatchObject({ recordId: 'other' });
      const beforeFailure = explained().length;
      fail = true;
      await wrapper.get('header > button').trigger('click');
      await flushPromises();
      expect(explained()).toHaveLength(beforeFailure);
      expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
      expect(wrapper.find('.diagnosis [aria-live]').exists()).toBe(false);
      session.value = Symbol();
      await flushPromises();
      expect(wrapper.find('.record-field').exists()).toBe(false);
    } else {
      expect(wrapper.get('.record-field').findComponent(ReferencePicker).exists()).toBe(false);
      expect(wrapper.text()).toContain('无法搜索此列表');
      expect(requests.some((r) => r.path === '/sales.m0/query')).toBe(false);
    }
  },
);

it('verifies a revoked action from the authorized catalogue even when all grants are gone', async () => {
  const { wrapper, requests } = await setup(
    false,
    { userId: 'user2', tenantId: 'tenant1', moduleAlias: 'sales.m0', actionCode: 'export' },
    (req) => {
      if (req.path.endsWith('/permissions/explain'))
        return {
          ...explanation(req.body as Parameters<typeof explanation>[0]),
          actionRoleIds: [],
          actionAllowed: false,
          decision: 'ACTION_DENIED',
        };
    },
  );
  expect(wrapper.text()).toContain('未获得「导出」权限');
  expect(requests.map((r) => r.path).filter((path) => path !== '/iam.permission_query/accounts')).toEqual([
    '/iam.permission_query/overview/user2',
    '/iam.role/permissions/explain',
  ]);
  expect(requests.at(-1)?.body).toEqual({ userId: 'user2', moduleAlias: 'sales.m0', actionCode: 'export' });
});
it('never uses an unlisted action from a URL to request a diagnosis', async () => {
  const { requests } = await setup(false, {
    userId: 'user1',
    moduleAlias: 'sales.m0',
    actionCode: 'notListed',
  });
  expect(requests.map((r) => r.path).filter((path) => path !== '/iam.permission_query/accounts')).toEqual([
    '/iam.permission_query/overview/user1',
  ]);
});

it('rechecks the same record once at expiration and removes stale passing evidence', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
  try {
    const until = Date.now() + 10000;
    const source = {
      ...overview().sources[0]!,
      grantId: 'holiday',
      expiresAt: new Date(until).toISOString(),
    };
    const { wrapper, requests } = await setup(
      false,
      { userId: 'user1', tenantId: 'tenant1', moduleAlias: 'sales.m0', actionCode: 'view' },
      (req) => {
        const expired = Date.now() >= until;
        if (req.path.endsWith('/overview/user1')) return { ...overview(), sources: expired ? [] : [source] };
        if (req.path.endsWith('/explain')) {
          const result = explanation(req.body as Parameters<typeof explanation>[0]);
          return expired
            ? {
                ...result,
                roles: [],
                actionRoleIds: [],
                scopes: [],
                recordResult: 'ACTION_DENIED',
                decision: 'ACTION_DENIED',
                actionAllowed: false,
              }
            : {
                ...result,
                roles: [source],
                scopes: result.scopes.map((scope) => ({ ...scope, grantId: 'holiday' })),
              };
        }
      },
    );
    expect(wrapper.get('.evidence').text()).toContain('至 ');
    wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
    await flushPromises();
    wrapper.getComponent(UiInput).vm.$emit('update:value', 'only-record');
    await flushPromises();
    await wrapper
      .findAll('button')
      .find((item) => item.text() === '诊断')!
      .trigger('click');
    await flushPromises();
    expect(wrapper.text()).toContain('命中记录');
    await vi.advanceTimersByTimeAsync(9999);
    expect(requests.filter((r) => r.path.endsWith('/explain'))).toHaveLength(2);
    await vi.advanceTimersByTimeAsync(1);
    await flushPromises();
    expect(requests.filter((r) => r.path.endsWith('/overview/user1'))).toHaveLength(2);
    expect(requests.filter((r) => r.path.endsWith('/explain'))).toHaveLength(3);
    expect(requests.at(-1)?.body).toEqual({
      userId: 'user1',
      moduleAlias: 'sales.m0',
      actionCode: 'view',
      recordId: 'only-record',
    });
    expect(wrapper.text()).toContain('未获得「查看」权限');
    expect(wrapper.text()).not.toContain('命中记录');
  } finally {
    vi.useRealTimers();
  }
});

it('immediately rechecks a response that arrived across a deadline and rate limits a fast browser clock', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
  try {
    const until = Date.now() + 1000;
    const data = overview();
    data.sources[0] = { ...data.sources[0]!, grantId: 'stale', expiresAt: new Date(until).toISOString() };
    let reads = 0;
    const { wrapper } = await setup(false, { userId: 'user1' }, (req) => {
      if (!req.path.endsWith('/overview/user1')) return;
      if (++reads === 1) vi.setSystemTime(until + 1);
      return reads < 3 ? data : { ...data, sources: [] };
    });
    await vi.advanceTimersByTimeAsync(2);
    await flushPromises();
    expect(reads).toBe(2);
    await vi.advanceTimersByTimeAsync(20000);
    expect(reads).toBe(2);
    await vi.advanceTimersByTimeAsync(10000);
    await flushPromises();
    expect(reads).toBe(3);
    expect(wrapper.find('.source').exists()).toBe(false);
    await vi.advanceTimersByTimeAsync(90000);
    expect(reads).toBe(3);
  } finally {
    vi.useRealTimers();
  }
});

it('shows separate temporary and permanent sources when a role grants an action without data rules', async () => {
  const { wrapper } = await setup(
    false,
    { userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' },
    (req) => {
      if (!req.path.endsWith('/explain')) return;
      const data = explanation(req.body as Parameters<typeof explanation>[0]);
      return {
        ...data,
        scopes: [],
        roles: [
          { ...data.roles[0], grantId: 'permanent' },
          { ...data.roles[0], grantId: 'temporary', expiresAt: '2099-03-03T00:00:00Z' },
        ],
      };
    },
  );
  expect(wrapper.text()).toContain('长期有效');
  expect(wrapper.text()).toContain('至 2099');
});

it('never shares the expired-response cooldown between accounts in the same tab', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
  try {
    const counts = new Map<string, number>();
    const { props } = await setup(false, { userId: 'user1' }, (req) => {
      if (!req.path.includes('/overview/')) return;
      const id = req.path.split('/').at(-1)!;
      counts.set(id, (counts.get(id) ?? 0) + 1);
      const data = overview();
      return {
        ...data,
        userId: id,
        sources: [{ ...data.sources[0], grantId: id, expiresAt: '2001-01-01T00:00:00Z' }],
      };
    });
    await vi.advanceTimersByTimeAsync(2);
    await flushPromises();
    expect(counts.get('user1')).toBe(2);
    props.value = { userId: 'user2' };
    await flushPromises();
    await vi.advanceTimersByTimeAsync(2);
    await flushPromises();
    expect(counts.get('user2')).toBe(2);
  } finally {
    vi.useRealTimers();
  }
});

it('summarizes only contributing matches for the record, separately for view and export', async () => {
  const data = overview();
  const role = data.roles[0]!;
  data.roles.push(
    { ...role, id: 'own', title: '临时合同导出' },
    { ...role, id: 'other', title: '普通查阅员' },
  );
  const result = explanation({
    userId: data.userId,
    moduleAlias: 'sales.m0',
    actionCode: 'view',
    recordId: 'contract',
  });
  const matched = result.scopes[0]!;
  result.actionRoleIds = ['sales', 'own', 'other'];
  result.scopes.push(
    { ...matched, sourceId: 'another-job' },
    { ...matched, roleId: 'other', effective: 'owner', matched: false },
    { ...matched, roleId: 'own', contributes: false, matched: true },
    { ...matched, roleId: 'own', matched: undefined },
    { ...matched, roleId: 'own', actionCode: 'export', effective: 'owner' },
  );
  const wrapper = mount(PermissionDiagnosis, { props: { overview: data, result } });
  cleanup.push(() => wrapper.unmount());
  const summary = () => wrapper.get('.diagnosis').text();
  expect(summary()).toContain('命中范围');
  expect(summary().match(/销售负责人/g)).toHaveLength(1);
  expect(summary()).toContain('本部门');
  expect(summary()).not.toContain('临时合同导出');
  expect(summary()).not.toContain('普通查阅员');
  expect(wrapper.text()).toContain('普通查阅员');
  await wrapper.setProps({ result: { ...result, actionCode: 'export' } });
  const lines = wrapper.findAll('.matched').map((row) => row.text());
  expect(lines).toHaveLength(2);
  expect(lines[0]).toMatch(/查看范围.*销售负责人.*本部门/);
  expect(lines[1]).toMatch(/导出范围.*临时合同导出.*本人归属/);
  await wrapper.setProps({
    result: {
      ...result,
      decision: 'ACTION_DEFAULT_GRANT',
      scopes: [{ actionCode: 'view', defaultGrant: 'OWNER', contributes: true, matched: true }],
    },
  });
  expect(summary()).toContain('动作默认规则');
  expect(summary()).toContain('本人归属');
  expect(summary()).not.toContain('普通查阅员');
  await wrapper.setProps({
    result: {
      ...result,
      decision: 'ACTION_DEFAULT_GRANT',
      scopes: [
        { actionCode: 'view', defaultGrant: 'OWNER', contributes: true, matched: false },
        { ...matched, effective: 'all' },
      ],
    },
  });
  expect(summary()).toContain('通过动作的默认规则获得权限');
  expect(summary()).toMatch(/销售负责人.*授权范围内的全部数据/);
  expect(wrapper.text()).not.toContain('全部数据（当前租户）');
  expect(summary()).not.toContain('动作默认规则');
  await wrapper.setProps({ result: { ...result, decision: 'TENANT_ADMIN_GRANTED', scopes: [] } });
  expect(summary()).toContain('租户管理员身份允许执行');
  expect(summary()).not.toContain('销售负责人');
  await wrapper.setProps({ result: { ...result, scopes: [] } });
  expect(summary()).toContain('通过角色获得此动作');
  expect(summary()).toContain('销售负责人');
  await wrapper.setProps({ result: { ...result, scopes: [{ ...matched, matched: undefined }] } });
  expect(summary()).not.toContain('命中范围');
  expect(summary()).not.toContain('普通查阅员');
  await wrapper.setProps({ result: { ...result, recordResult: 'NOT_REQUESTED' } });
  expect(summary()).toContain('普通查阅员');
  expect(summary()).not.toContain('命中范围');
});

it.each([
  ['ASSIGNEE', '本人归属或负责', 'assignee', '本人负责'],
  ['MEMBER', '本人归属、负责或参与', 'member', '本人参与'],
] as const)(
  'distinguishes the cumulative default %s from an explicit role policy',
  (policy, label, effective, single) => {
    const result = explanation({
      userId: 'user1',
      moduleAlias: 'sales.m0',
      actionCode: 'view',
      recordId: 'contract',
    });
    result.decision = 'ACTION_DEFAULT_GRANT';
    result.scopes = [
      { actionCode: 'view', defaultGrant: policy, contributes: true, matched: true },
      { ...result.scopes[0]!, effective, matched: false },
    ];
    const wrapper = mount(PermissionDiagnosis, { props: { overview: overview(), result } });
    cleanup.push(() => wrapper.unmount());
    expect(wrapper.get('.matched').text()).toContain(label);
    const rows = wrapper.findAll('.evidence');
    expect(rows[0]!.text()).toContain(label);
    expect(rows[1]!.text()).toContain(single);
    expect(rows[1]!.text()).not.toContain(label);
  },
);

it('restores the operator’s current panel and conditions while a different verification link supersedes them', async () => {
  const url = { userId: 'user1', tenantId: 'tenant1', moduleAlias: 'sales.m0', actionCode: 'export' };
  const { wrapper, props, visible, requests, setTitle } = await setup(false, url);
  const checks = () => requests.filter((req) => req.path.endsWith('/explain'));
  expect(setTitle).toHaveBeenLastCalledWith('inspection', 'zsan · 导出');
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'dept-contract');
  await flushPromises();
  await wrapper.get('.fields > button').trigger('click');
  await flushPromises();
  expect(checks()).toHaveLength(2);
  await wrapper.get('nav button').trigger('click');
  await flushPromises();
  expect(setTitle).toHaveBeenLastCalledWith('inspection', 'zsan · 权限查询');
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(wrapper.find('.overview').exists()).toBe(true);
  expect(checks()).toHaveLength(2);
  await wrapper.findAll('nav button')[1]!.trigger('click');
  await flushPromises();
  expect(wrapper.getComponent(UiInput).props('value')).toBe('dept-contract');
  expect(checks()).toHaveLength(3);
  expect(checks().at(-1)?.body).toMatchObject({ recordId: 'dept-contract', actionCode: 'export' });
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'draft-only');
  await flushPromises();
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(wrapper.getComponent(UiInput).props('value')).toBe('draft-only');
  expect(checks()).toHaveLength(3);
  visible.value = false;
  await flushPromises();
  props.value = { ...url, actionCode: 'view' };
  visible.value = true;
  await flushPromises();
  expect(setTitle).toHaveBeenLastCalledWith('inspection', 'zsan · 查看');
  expect(wrapper.getComponent(UiInput).props('value')).toBe('');
  expect(checks()).toHaveLength(4);
  expect(checks().at(-1)?.body).toEqual({ userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' });
});

it('drops hidden record input across sessions and does not automatically inspect an unlisted action', async () => {
  let removed = false;
  const { wrapper, visible, session, requests } = await setup(false, { userId: 'user1' }, (req) => {
    if (removed && req.path.endsWith('/overview/user1')) return { ...overview(), actions: [] };
  });
  await wrapper.get('.entry button').trigger('click');
  await flushPromises();
  wrapper.getComponent(UiRadioGroup).vm.$emit('update:value', 'id');
  await flushPromises();
  wrapper.getComponent(UiInput).vm.$emit('update:value', 'private-contract');
  await flushPromises();
  await wrapper.get('.fields > button').trigger('click');
  await flushPromises();
  visible.value = false;
  await flushPromises();
  removed = true;
  visible.value = true;
  await flushPromises();
  expect(wrapper.find('.diagnosis [aria-live]').exists()).toBe(false);
  expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
  visible.value = false;
  await flushPromises();
  session.value = Symbol();
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(wrapper.find('.overview').exists()).toBe(true);
  await wrapper.findAll('nav button')[1]!.trigger('click');
  await flushPromises();
  expect(wrapper.getComponent(UiInput).props('value')).toBe('');
  expect(requests.filter((req) => req.path.endsWith('/explain'))).toHaveLength(2);
});

it('distinguishes clicking the same verification again from simply focusing the cached tab', async () => {
  const { wrapper, visible, requests, reopen } = await setup(false, {
    userId: 'user1',
    tenantId: 'tenant1',
    moduleAlias: 'sales.m0',
    actionCode: 'export',
  });
  const checks = () => requests.filter((req) => req.path.endsWith('/explain'));
  expect(checks()).toHaveLength(1);
  await wrapper.get('nav button').trigger('click');
  await flushPromises();
  wrapper.get('.overview').getComponent(UiInput).vm.$emit('update:value', '销售');
  await flushPromises();
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  expect(wrapper.get('.overview').getComponent(UiInput).props('value')).toBe('销售');
  expect(checks()).toHaveLength(1);
  visible.value = false;
  await flushPromises();
  reopen();
  visible.value = true;
  await flushPromises();
  expect(checks()).toHaveLength(2);
  expect(checks().at(-1)?.body).toMatchObject({ actionCode: 'export' });
  expect(wrapper.find('.fields').exists()).toBe(true);
});

it('does not consume a verification request before a slow overview is superseded', async () => {
  let release!: (value: ReturnType<typeof overview>) => void;
  const pending = new Promise<ReturnType<typeof overview>>((resolve) => {
    release = resolve;
  });
  let calls = 0;
  const { visible, requests } = await setup(
    false,
    { userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'export' },
    (req) => {
      if (req.path.endsWith('/overview/user1') && ++calls === 1) return pending;
    },
  );
  visible.value = false;
  await flushPromises();
  visible.value = true;
  await flushPromises();
  release(overview());
  await flushPromises();
  const checks = requests.filter((req) => req.path.endsWith('/explain'));
  expect(checks).toHaveLength(1);
  expect(checks[0]?.body).toMatchObject({ userId: 'user1', actionCode: 'export' });
});

it('does not use the previous catalogue while a fresh overview is pending', async () => {
  let release!: (value: ReturnType<typeof overview>) => void;
  const pending = new Promise<ReturnType<typeof overview>>((resolve) => {
    release = resolve;
  });
  let refresh = false;
  const { wrapper, requests } = await setup(
    false,
    { userId: 'user1', moduleAlias: 'sales.m0', actionCode: 'view' },
    (req) => {
      if (req.path.endsWith('/overview/user1') && refresh) return pending;
    },
  );
  expect(wrapper.text()).toContain('功能权限通过');
  refresh = true;
  await wrapper.get('header > button').trigger('click');
  await flushPromises();
  expect(wrapper.find('.fields').exists()).toBe(false);
  expect(wrapper.find('.overview').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('功能权限通过');
  release({ ...overview(), actions: [] });
  await flushPromises();
  expect(wrapper.get('.fields > button').attributes('disabled')).toBeDefined();
  expect(requests.filter((req) => req.path.endsWith('/explain'))).toHaveLength(1);
});

it('identifies the blocked position, restriction level and issuer while another assignment still works', () => {
  const data = overview();
  const result = explanation({
    userId: data.userId,
    moduleAlias: 'sales.m0',
    actionCode: 'view',
    recordId: 'contract',
  });
  result.blockedSources = [
    { grantId: 'blocked', roleId: 'sales', source: '杭州分部', restrictedAt: '华东', issuer: '总部' },
  ];
  const wrapper = mount(PermissionDiagnosis, { props: { overview: data, result } });
  cleanup.push(() => wrapper.unmount());
  expect(wrapper.get('.diagnosis').text()).toContain(
    '杭州分部的「销售负责人」未生效。总部限制了「华东」及其下级使用该模块。',
  );
  expect(wrapper.get('.active-jobs').text()).toContain('华东分公司');
  expect(wrapper.get('.matched').text()).toContain('销售负责人');
});
