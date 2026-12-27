import { flushPromises, mount } from '@vue/test-utils';
import { defineComponent, h } from 'vue';
import { afterEach, expect, it, vi } from 'vitest';
import {
  createLanguageContext,
  provideLanguageContext,
  provideModuleContextConfig,
  provideWorkspaceUnsavedStateRegistrar,
} from '@muyun/web-core';
import { confirmAction, UiInput, UiSelect, UiModal, UiCheckbox } from '@muyun/vue-ui-antdv';
import RoleManagementView from '@/views/RoleManagementView.vue';
import RolePermissionReview from '@/views/RolePermissionReview.vue';
import RoleScopeEditor from '@/views/RoleScopeEditor.vue';
import RoleMembersPanel from '@/views/RoleMembersPanel.vue';
import { roleHttp, roles, workspace } from './roleFixtures';

vi.mock('@muyun/vue-ui-antdv', async (load) => ({
  ...(await load<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: vi.fn(async () => false),
}));

const cleanup: (() => void)[] = [];
afterEach(() => {
  cleanup.splice(0).forEach((f) => f());
  document.body.replaceChildren();
  vi.clearAllMocks();
});
async function setup(
  respond?: Parameters<typeof roleHttp>[0],
  target?: { roleId: string; selectionKey: string; memberTenantId: string },
) {
  const { http, requests } = roleHttp(respond);
  const language = createLanguageContext({ languageTag: 'zh-CN' });
  let dirty = () => false;
  const wrapper = mount(
    defineComponent({
      setup() {
        provideModuleContextConfig({ http });
        provideLanguageContext(language);
        provideWorkspaceUnsavedStateRegistrar({
          registerUnsavedState(_source, isDirty) {
            dirty = isDirty;
            return () => {};
          },
        });
        return () => h(RoleManagementView, target);
      },
    }),
    { attachTo: document.body },
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  function button(name: string) {
    const match = wrapper.findAll('button').find((b) => b.text() === name);
    expect(match, wrapper.text().slice(0, 240)).toBeDefined();
    return match!;
  }
  return { wrapper, language, requests, button, dirty: () => dirty() };
}
it('keeps one reversible draft across tabs and saves a versioned subset after review', async () => {
  const { wrapper, requests, button, dirty } = await setup();
  expect(wrapper.text()).toContain('销售负责人');
  expect(requests.find((r) => r.path === '/iam.role/query')?.headers?.['X-MuYun-Page-Selection']).toEqual(
    JSON.stringify({ kind: 'roleScope', key: 'opaque' }),
  );
  expect(dirty()).toBe(false);
  const scope = wrapper.get('[data-module="sales.m0"] [data-action="view"] .scope-link');
  expect(scope.text()).toBe('本部门');
  expect(scope.attributes('aria-label')).toBe('客户管理 · 查看 · 本部门 · 默认');
  await scope.trigger('click');
  await flushPromises();
  const editor = wrapper.getComponent(RoleScopeEditor);
  expect(editor.findComponent(UiCheckbox).exists()).toBe(false);
  editor.getComponent(UiSelect).vm.$emit('update:value', 'owner');
  await flushPromises();
  editor.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(dirty()).toBe(true);
  await button('数据范围').trigger('click');
  await flushPromises();
  expect(wrapper.get('.scopes').text()).toContain('客户管理');
  expect(wrapper.get('.scopes').text()).not.toContain('必须单独设置的动作不能恢复默认');
  const read = wrapper.get('.default-fields').findAllComponents(UiSelect)[0]!;
  read.vm.$emit('update:value', 'all');
  await flushPromises();
  await button('功能权限').trigger('click');
  await flushPromises();
  expect(scope.text()).toContain('本人归属');
  expect(wrapper.get('[data-module="sales.m1"] [data-action="view"]').text()).toContain('全部数据');
  await button('核对并保存').trigger('click');
  await flushPromises();
  const review = wrapper.getComponent(RolePermissionReview);
  expect(review.props('memberCount')).toBe(3);
  expect(review.props('summary').inheritedModules.map((item) => item.row.moduleAlias)).toEqual([
    'sales.m4',
    'sales.m1',
    'sales.m2',
  ]);
  expect(review.props('summary').sensitive).toBe(true);
  expect(requests.some((r) => r.path.endsWith('/replace'))).toBe(false);
  review.vm.$emit('save');
  await flushPromises();
  const saves = requests.filter((r) => r.path.endsWith('/replace'));
  expect(saves).toHaveLength(1);
  expect(saves[0]?.body).toEqual({
    version: 4,
    defaults: { read: 'all', update: 'owner', delete: 'owner' },
    actions: [
      {
        moduleAlias: 'sales.m0',
        actionCode: 'view',
        granted: true,
        dataScopePolicy: 'owner',
        tenantScopePolicy: 'currentTenant',
      },
    ],
  });
  expect(dirty()).toBe(false);
});
it('adds only server-declared shortcuts, keeps scope exceptions and preserves edits when language changes', async () => {
  const { wrapper, language, button, dirty } = await setup();
  const row = wrapper.get('[data-module="sales.m5"]');
  row.getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  const columns = () =>
    wrapper
      .findAll('thead th')
      .slice(1, 7)
      .map((cell) => cell.text());
  expect(columns()).toEqual(['菜单访问', '查看', '新建', '编辑', '删除', '导出']);
  expect(button('添加编辑').attributes('title')).toContain('菜单访问、查看、新建和编辑');
  await button('添加编辑').trigger('click');
  const checked = () =>
    row
      .findAll('[data-action]')
      .filter((cell) => cell.getComponent(UiCheckbox).props('checked'))
      .map((cell) => cell.attributes('data-action'));
  expect(checked()).toEqual(['menu', 'view', 'create', 'update']);
  expect(dirty()).toBe(true);
  language.setLanguage('en');
  await flushPromises();
  expect(wrapper.get('nav').text()).toContain('Data scope');
  expect(columns()).toEqual(['Menu access', 'View', 'Create', 'Edit', 'Delete', 'Export']);
  expect(button('Add edit access').attributes('title')).toContain('Menu access, View, Create and Edit');
  expect(checked()).toEqual(['menu', 'view', 'create', 'update']);
  language.setLanguage('zh-CN');
  await flushPromises();
  await button('撤销修改').trigger('click');
  await flushPromises();
  expect(dirty()).toBe(false);
  expect(checked()).toEqual([]);
});
it.each([0, undefined])('keeps sensitive warnings when the member count is %s', async (count) => {
  const { wrapper, button } = await setup((req) => {
    if (!req.path.endsWith('-members/count')) return;
    if (count === undefined) throw new Error('member count unavailable');
    return count;
  });
  wrapper
    .get('[data-module="sales.m0"] [data-action="delete"]')
    .getComponent(UiCheckbox)
    .vm.$emit('change', true);
  await flushPromises();
  await button('核对并保存').trigger('click');
  await flushPromises();
  expect(wrapper.getComponent(RolePermissionReview).props('memberCount')).toBe(count);
  expect(document.body.textContent).toContain('涉及敏感动作或可能扩大数据范围');
  expect(document.body.textContent?.includes('请核对受影响的成员')).toBe(count !== 0);
  expect(document.body.textContent).not.toContain('其他来源的授权仍可能生效');
});

it('keeps export independent and requires an explicit range for a custom action', async () => {
  const { wrapper, button } = await setup();
  const row = wrapper.get('[data-module="sales.m5"]');
  row.get('[data-action="export"]').getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  const dialog = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  expect(dialog.props('cancelText')).toBe('只添加导出');
  dialog.vm.$emit('cancel');
  await flushPromises();
  expect(row.get('[data-action="view"]').getComponent(UiCheckbox).props('checked')).toBe(false);
  await button('补充查看').trigger('click');
  await flushPromises();
  expect(row.get('[data-action="view"]').getComponent(UiCheckbox).props('checked')).toBe(true);
  await row.get('.more button').trigger('click');
  row.get('[data-action="approve"]').getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  expect(
    wrapper
      .getComponent(RoleScopeEditor)
      .getComponent(UiSelect)
      .props('options')
      .some((o) => o.value === 'roleDefault'),
  ).toBe(false);
  expect(button('核对并保存').attributes('disabled')).toBeDefined();
});
it('distinguishes groups, managed roles and disabled roles, without loading disabled workspaces', async () => {
  const { wrapper, button, requests } = await setup();
  await wrapper.get('[data-role-id="group"]').trigger('click');
  await flushPromises();
  expect(wrapper.get('nav').text()).toContain('包含的角色');
  expect(wrapper.get('nav').text()).not.toContain('功能权限');
  await button('权限概览').trigger('click');
  await flushPromises();
  expect(wrapper.get('.role-overview').text()).toContain('销售负责人');
  await wrapper.get('[data-role-id="admin"]').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('租户管理员的权限');
  expect(wrapper.get('article header').text()).not.toContain('项授权');
  expect(wrapper.find('.copy-role').exists()).toBe(false);
  expect(wrapper.get('[data-module] .module').getComponent(UiCheckbox).props('disabled')).toBe(true);
  await wrapper.get('[data-role-id="retired"]').trigger('click');
  await flushPromises();
  expect(wrapper.find('[role="tablist"]').exists()).toBe(false);
  expect(wrapper.get('.role-form').text()).toContain('分配方式');
  expect(requests.some((r) => r.path.includes('retired/permissions'))).toBe(false);
});
it('shows the source of system privileges instead of an empty grant matrix for administrators', async () => {
  const data = workspace('admin');
  for (const module of data.matrix!.modules) {
    for (const action of module.actions) action.granted = false;
  }
  const { wrapper } = await setup((r) => (r.path.endsWith('/admin/permissions') ? data : undefined));
  await wrapper.get('[data-role-id="admin"]').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('租户管理员的权限由系统身份提供');
  expect(wrapper.get('article header').text()).not.toContain('0 项授权');
  expect(wrapper.get('nav').text()).toBe('角色成员基本设置');
  expect(wrapper.getComponent(RoleMembersPanel).props('readonly')).toBe(true);
  expect(wrapper.find('[data-module]').exists()).toBe(false);
});
it('loads members in a separate draft and never offers direct removal of inherited or directory rows', async () => {
  const { button, wrapper, dirty } = await setup();
  await button('角色成员').trigger('click');
  await flushPromises();
  const panel = wrapper.getComponent(RoleMembersPanel);
  expect(panel.text()).toContain('目录同步');
  expect(panel.text()).toContain('华东销售组');
  expect(panel.findAll('button').filter((b) => b.text() === '移除')).toHaveLength(1);
  await button('移除').trigger('click');
  expect(dirty()).toBe(true);
  await button('撤销修改').trigger('click');
  expect(dirty()).toBe(false);
});
it('keeps the current tab for compatible roles and falls back when the new role has different tabs', async () => {
  const { wrapper, button, requests } = await setup();
  const select = async (id: string) => {
    await wrapper.get('[data-role-id="' + id + '"]').trigger('click');
    await flushPromises();
  };
  const active = () => wrapper.get('[role="tab"][aria-selected="true"]').text();
  await button('角色成员').trigger('click');
  await flushPromises();
  await select('consultant');
  expect(active()).toBe('角色成员');
  expect(requests.some((r) => r.path.endsWith('/consultant/employment-members'))).toBe(true);
  await select('auditor');
  expect(active()).toBe('角色成员');
  expect(requests.some((r) => r.path.endsWith('/auditor/account-members'))).toBe(true);
  await button('数据范围').trigger('click');
  await flushPromises();
  await select('sales');
  expect(active()).toBe('数据范围');
  await select('group');
  expect(active()).toBe('包含的角色');
  await select('sales');
  expect(active()).toBe('功能权限');
});

it('uses the backend scope defaults when creating a role and hides technical inputs', async () => {
  const { button, requests, wrapper } = await setup((req) =>
    req.path.endsWith('/insert')
      ? { data: { id: 'sales', title: '测试' }, changeSetId: 'create-role' }
      : undefined,
  );
  await button('新建角色').trigger('click');
  await flushPromises();
  const modal = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  expect(document.body.textContent).toContain('按任职分配');
  expect(document.body.textContent).toContain('本人、所在部门或机构');
  expect(document.body.textContent).toContain('不随任职变化');
  modal.getComponent(UiInput).vm.$emit('update:value', '测试');
  await flushPromises();
  modal.vm.$emit('confirm');
  await flushPromises();
  expect(requests.find((r) => r.path.endsWith('/insert'))?.body).toMatchObject({
    title: '测试',
    roleKind: 'standard',
    assignmentType: 'employment',
    ownerScopeId: 'tenant1',
    sharePolicy: 'tenant',
  });
});

it('finds a similar role on a later page and opens only the intended role for editing', async () => {
  const first = Array.from({ length: 100 }, (_, i) => ({
    ...roles[0]!,
    id: i === 0 ? 'sales' : 'regional-' + i,
    title: i === 0 ? '销售主管（区域）' : '分区经理 ' + i,
  }));
  const { wrapper, requests } = await setup((req) => {
    if (req.path !== '/iam.role/query') return;
    const { pageNum, pageSize } = (req.body as { page: { pageNum: number; pageSize: number } }).page;
    const records = pageNum === 1 ? first : [{ ...roles[1]!, title: '销售主管' }];
    return { records, pageNum, pageSize, total: 101, pages: 2, totalKnown: true };
  });
  expect(wrapper.findAll('.role-row')).toHaveLength(101);
  wrapper.get('aside').getComponent(UiInput).vm.$emit('update:value', '销售主管');
  await flushPromises();
  expect(wrapper.findAll('.role-row')).toHaveLength(2);
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(wrapper.get('article h2').text()).toBe('销售主管');
  expect(wrapper.get('[aria-current="true"]').attributes('data-role-id')).toBe('consultant');
  expect(requests.filter((r) => r.path.endsWith('/permissions')).map((r) => r.path)).toEqual([
    '/iam.role/sales/permissions',
    '/iam.role/consultant/permissions',
  ]);
});

it('renders large catalogues incrementally and applies shortcuts to all filtered modules, including off-screen rows', async () => {
  const data = workspace();
  for (let i = 0; i < 112; i++) {
    const moduleAlias = 'sales.extra' + i;
    data.modules.push({
      moduleAlias,
      title: '项目 ' + i,
      applicationAlias: 'sales',
      applicationTitle: '销售管理',
    });
    data.matrix!.modules.push({
      moduleAlias,
      actions: [{ moduleAlias, actionCode: 'menu', shortcut: 'read', title: '菜单', granted: false }],
    });
  }
  const { wrapper, button } = await setup((req) => (req.path.endsWith('/permissions') ? data : undefined));
  const matrix = wrapper.get('.matrix');
  expect(matrix.findAll('[data-module]').length).toBeLessThan(124);
  matrix.getComponent(UiInput).vm.$emit('update:value', '项目');
  await flushPromises();
  matrix.get('thead').getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  expect(matrix.text()).toContain('选中 112 个模块');
  await button('添加只读').trigger('click');
  await button('核对并保存').trigger('click');
  await flushPromises();
  const summary = wrapper.getComponent(RolePermissionReview).props('summary');
  expect(summary.actions).toHaveLength(112);
  expect(document.body.textContent).not.toContain('其他来源的授权仍可能生效');
  expect(summary.actions.every((action) => action.moduleAlias.startsWith('sales.extra'))).toBe(true);
  expect(summary.actions.at(-1)?.moduleAlias).toEqual('sales.extra111');
});

it('names the old and new reference dependencies in the review and sends only their identifiers', async () => {
  const data = workspace();
  const action = data.matrix!.modules[0]!.actions.find((a) => a.actionCode === 'view')!;
  Object.assign(action, {
    dataScopePolicy: 'referenceDependency',
    referenceFieldId: 'left',
    referenceActionCode: 'view',
  });
  const catalog = data.catalog!;
  catalog.options.push({ code: 'referenceDependency', title: '跟随关联记录', allowedAsDefault: false });
  catalog.referenceDependencies = ['主合同', '补充合同'].map((title, i) => ({
    title,
    referenceFieldId: i ? 'right' : 'left',
    targetModuleAlias: 'sales.agreement',
    targetModuleTitle: '合同管理',
    referenceActionCode: 'view',
    referenceActionTitle: '查看',
  }));
  const { wrapper, button, requests } = await setup((r) =>
    r.path.endsWith('/permissions') ? data : r.path.includes('dataScopePolicyCatalog') ? catalog : undefined,
  );
  const open = async () => {
    await wrapper.get('[data-module="sales.m0"] [data-action="view"] .scope-link').trigger('click');
    await flushPromises();
    return wrapper.getComponent(RoleScopeEditor);
  };
  const editor = await open();
  const picker = editor.findAllComponents(UiSelect).at(-1)!;
  expect(picker.props('value')).toBe('0');
  picker.vm.$emit('update:value', '1');
  await flushPromises();
  editor.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  const reopened = await open();
  expect(reopened.findAllComponents(UiSelect).at(-1)!.props('value')).toBe('1');
  expect(requests.filter((r) => r.path.includes('dataScopePolicyCatalog'))).toHaveLength(1);
  reopened.getComponent(UiModal).vm.$emit('cancel');
  await flushPromises();
  await button('核对并保存').trigger('click');
  await flushPromises();
  expect(document.body.textContent).toMatch(/主合同 · 合同管理 · 查看.*→.*补充合同 · 合同管理 · 查看/s);
  wrapper.getComponent(RolePermissionReview).vm.$emit('save');
  await flushPromises();
  expect(requests.find((r) => r.path.endsWith('/replace'))?.body).toMatchObject({
    actions: [
      { dataScopePolicy: 'referenceDependency', referenceFieldId: 'right', referenceActionCode: 'view' },
    ],
  });
});

it('distinguishes a cross-tenant grant from an inherited data range and restores both together', async () => {
  const data = workspace();
  data.catalog!.crossTenantAllowed = true;
  const { wrapper, button, dirty, requests } = await setup((r) =>
    r.path.endsWith('/permissions')
      ? data
      : r.path.includes('dataScopePolicyCatalog')
        ? data.catalog
        : undefined,
  );
  await wrapper.get('[data-module="sales.m0"] [data-action="view"] .scope-link').trigger('click');
  await flushPromises();
  const editor = wrapper.getComponent(RoleScopeEditor);
  editor.getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  expect(document.body.textContent).toContain('实际访问仍受各自的管理范围');
  editor.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(dirty()).toBe(true);
  await button('核对并保存').trigger('click');
  await flushPromises();
  const review = wrapper.getComponent(RolePermissionReview);
  expect(review.props('summary').sensitive).toBe(true);
  expect(review.props('summary').actions).toMatchObject([
    { dataScopePolicy: 'roleDefault', tenantScopePolicy: 'allTenants' },
  ]);
  expect(document.body.textContent).toContain('本部门 · 默认 · 跨租户');
  review.vm.$emit('cancel');
  await flushPromises();
  await button('数据范围').trigger('click');
  await flushPromises();
  const exception = wrapper.findAll('.exception').find((row) => row.text().includes('客户管理'))!;
  expect(exception.text()).toContain('跨租户');
  expect(wrapper.get('.scopes').text()).toContain('仅影响跟随默认范围的动作');
  await exception
    .findAll('button')
    .find((b) => b.text() === '恢复默认范围')!
    .trigger('click');
  await flushPromises();
  expect(dirty()).toBe(false);
  expect(wrapper.get('.scopes').text()).not.toContain('跨租户');
  expect(requests.some((r) => r.path.endsWith('/replace'))).toBe(false);
});

it('protects the same draft when leaving for members or another role and discards it only after confirmation', async () => {
  const { button, wrapper, requests, dirty } = await setup();
  const checkbox = wrapper.get('[data-module="sales.m5"] [data-action="view"]').getComponent(UiCheckbox);
  checkbox.vm.$emit('change', true);
  await flushPromises();
  expect(dirty()).toBe(true);
  await button('数据范围').trigger('click');
  await flushPromises();
  expect(confirmAction).not.toHaveBeenCalled();
  await button('角色成员').trigger('click');
  await flushPromises();
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(confirmAction).toHaveBeenCalledTimes(2);
  expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('数据范围');
  expect(dirty()).toBe(true);
  expect(checkbox.props('checked')).toBe(true);
  expect(requests.filter((r) => r.path.endsWith('-members') || r.path.includes('/consultant/'))).toEqual([]);
  vi.mocked(confirmAction).mockResolvedValueOnce(true);
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(dirty()).toBe(false);
  expect(requests.some((r) => r.path.endsWith('/consultant/permissions'))).toBe(true);
  expect(requests.some((r) => r.path.endsWith('/replace'))).toBe(false);
});
it('offers a shared standard for membership and private copying without source edits', async () => {
  const { wrapper, requests, button } = await setup((r) => {
    if (r.path === '/iam.role/sales/permissions')
      return { ...workspace(), restrictedAt: { 'sales.m0': '华东' } };
    if (r.path === '/iam.role/shared/east/shared/overview') {
      const data = workspace();
      return {
        roleId: 'shared',
        modules: data.modules,
        restrictedAt: { 'sales.m0': '华东' },
        memberPermissions: [
          {
            id: 'shared',
            title: '总部标准',
            roleKind: 'standard',
            defaults: data.defaults,
            actions: data.matrix!.modules.flatMap((m) => m.actions).filter((a) => a.granted),
          },
        ],
      };
    }
    if (r.path === '/iam.role/shared')
      return [
        {
          id: 'shared',
          title: '总部标准',
          targetOrganizationId: 'east',
          assignmentType: 'employment',
          roleKind: 'standard',
        },
      ];
    if (r.path.endsWith('/copy')) return { data: 'consultant' };
  });
  expect(wrapper.get('[data-module="sales.m0"]').text()).toContain('「华东」及下级受限');
  await wrapper.get('[data-role-id="shared"]').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('公共角色由上级维护');
  expect(wrapper.text()).toContain('权限概览');
  expect(requests.some((r) => r.path === '/iam.role/shared/east/shared/overview')).toBe(true);
  expect(wrapper.text()).toContain('角色成员');
  expect(requests.some((r) => r.path === '/iam.role/shared/permissions')).toBe(false);
  await button('权限概览').trigger('click');
  await flushPromises();
  expect(wrapper.text()).toContain('「华东」及下级受限');
  expect(wrapper.text()).not.toContain('核对并保存');
  await button('复制角色').trigger('click');
  await flushPromises();
  const modal = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  expect(document.body.textContent).toContain('副本归当前机构私有');
  modal.vm.$emit('confirm');
  await flushPromises();
  expect(requests.some((r) => r.path === '/iam.role/shared/east/shared/copy')).toBe(true);
});
it('copies by identity and title without resubmitting the member list or authorization payload', async () => {
  const { button, wrapper, requests, dirty } = await setup((r) =>
    r.path.endsWith('/copy') ? { data: 'consultant' } : undefined,
  );
  await button('复制角色').trigger('click');
  await flushPromises();
  const modal = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  expect(document.body.textContent).toContain('不会复制成员');
  expect(modal.getComponent(UiInput).props('value')).toContain('销售负责人');
  modal.getComponent(UiInput).vm.$emit('update:value', '  销售顾问  ');
  await flushPromises();
  modal.vm.$emit('confirm');
  await flushPromises();
  const copies = requests.filter((r) => r.path.endsWith('/copy'));
  expect(copies).toHaveLength(1);
  expect(copies[0]?.path).toBe('/iam.role/sales/copy');
  expect(copies[0]?.body).toEqual({ title: '销售顾问' });
  expect(requests.at(-1)?.path).toBe('/iam.role/consultant/permissions');
  expect(dirty()).toBe(false);
});

it('retains the role and module search across save, but clears draft-only filters and selection', async () => {
  const { wrapper, button, dirty } = await setup();
  const roleSearch = () => wrapper.get('aside').getComponent(UiInput);
  const tools = () => wrapper.get('.matrix .tools');
  const target = '[data-module="sales.m3"]';
  roleSearch().vm.$emit('update:value', '销售');
  tools().getComponent(UiInput).vm.$emit('update:value', '回款');
  tools().findAllComponents(UiSelect)[0]!.vm.$emit('update:value', 'sales');
  await flushPromises();
  wrapper.get(target).getComponent(UiCheckbox).vm.$emit('change', true);
  await flushPromises();
  await button('添加只读').trigger('click');
  tools().findAllComponents(UiSelect)[1]!.vm.$emit('update:value', 'modified');
  await flushPromises();
  expect(dirty()).toBe(true);
  await button('数据范围').trigger('click');
  await flushPromises();
  wrapper.get('.default-fields').getComponent(UiSelect).vm.$emit('update:value', 'all');
  await flushPromises();
  const summary = wrapper.get('footer p').text();
  expect(summary).toBe('新增授权 2 项 · 调整默认范围 1 项 · 另有 4 项原有授权随之变化');
  await button('核对并保存').trigger('click');
  await flushPromises();
  expect(document.body.querySelector('.ant-modal-body')!.textContent).toContain(summary);
  wrapper.getComponent(RolePermissionReview).vm.$emit('save');
  await flushPromises();
  expect(dirty()).toBe(false);
  await button('功能权限').trigger('click');
  await flushPromises();
  expect(roleSearch().props('value')).toBe('销售');
  expect(tools().getComponent(UiInput).props('value')).toBe('回款');
  const [application, filter] = tools().findAllComponents(UiSelect);
  expect(application.props('value')).toBe('sales');
  expect(filter.props('value')).toBe('all');
  expect(wrapper.findAll('[data-module]')).toHaveLength(1);
  expect(wrapper.get(target).getComponent(UiCheckbox).props('checked')).toBe(false);
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(tools().getComponent(UiInput).props('value')).toBe('');
  expect(tools().findAllComponents(UiSelect)[0]!.props('value')).toBeUndefined();
});

it('sets a nonmatching editor aside without silently switching roles or discarding its draft', async () => {
  const { wrapper, button, dirty, requests } = await setup();
  const row = '[data-module="sales.m3"] [data-action="view"]';
  wrapper.get(row).getComponent(UiCheckbox).vm.$emit('change', true);
  wrapper.get('aside').getComponent(UiInput).vm.$emit('update:value', '财务');
  await flushPromises();
  expect(wrapper.get('article').isVisible()).toBe(false);
  expect(wrapper.get('.outside-filter').text()).toContain('销售负责人');
  expect(wrapper.findAll('.role-row')).toHaveLength(1);
  expect(dirty()).toBe(true);
  await button('清除搜索并继续配置').trigger('click');
  expect(wrapper.get('article').isVisible()).toBe(true);
  expect(wrapper.get(row).getComponent(UiCheckbox).props('checked')).toBe(true);
  expect(requests.some((req) => req.path.endsWith('/replace'))).toBe(false);
});

it('separates deselection from a reviewed grant reset including custom actions in the draft', async () => {
  const data = workspace();
  const action = data.matrix!.modules[0]!.actions.find((a) => a.actionCode === 'approve')!;
  Object.assign(action, { granted: true, dataScopePolicy: 'owner' });
  const { wrapper, dirty, button, requests } = await setup((req) =>
    req.path.endsWith('/permissions') ? data : undefined,
  );
  await button('数据范围').trigger('click');
  expect(wrapper.get('.scopes').text()).toContain('必须单独设置的动作不能恢复默认');
  await button('功能权限').trigger('click');
  const select = (id: string) =>
    wrapper
      .get('[data-module="' + id + '"] th.module')
      .getComponent(UiCheckbox)
      .vm.$emit('change', true);
  select('sales.m0');
  await flushPromises();
  await button('取消选择').trigger('click');
  expect(dirty()).toBe(false);
  expect(confirmAction).not.toHaveBeenCalled();
  select('sales.m1');
  await flushPromises();
  await button('清空授权').trigger('click');
  await flushPromises();
  const commonOnly = vi.mocked(confirmAction).mock.lastCall![0];
  expect(commonOnly.title).toBe('清空 1 个模块的 4 项授权？');
  expect(commonOnly.content).toBe('核对并保存后生效。');
  await button('取消选择').trigger('click');
  select('sales.m0');
  select('sales.m10');
  await flushPromises();
  await button('清空授权').trigger('click');
  await flushPromises();
  const review = vi.mocked(confirmAction).mock.lastCall![0];
  expect(review.title).toBe('清空 1 个模块的 5 项授权？');
  expect(review.content).toContain('包括更多动作中的授权');
  expect(review.details?.lines).toEqual(['销售管理 / 客户管理 · 菜单访问 / 查看 / 新建 / 编辑 / 审核合同']);
  expect(dirty()).toBe(false);
  vi.mocked(confirmAction).mockResolvedValueOnce(true);
  await button('清空授权').trigger('click');
  await flushPromises();
  expect(dirty()).toBe(true);
  expect(button('清空授权').attributes('disabled')).toBeDefined();
  expect(requests.some((req) => req.path.endsWith('/replace'))).toBe(false);
  await button('核对并保存').trigger('click');
  await flushPromises();
  expect(wrapper.getComponent(RolePermissionReview).props('summary').actions).toHaveLength(5);
  expect(document.body.textContent).toContain('其他来源的授权仍可能生效');
});

it('keeps cross-tenant inheritance visible even for two grants with the same effective scope', async () => {
  const data = workspace();
  data.catalog!.crossTenantAllowed = true;
  for (const [index, policy] of ['roleDefault', 'department'].entries()) {
    Object.assign(data.matrix!.modules[index]!.actions.find((a) => a.actionCode === 'view')!, {
      dataScopePolicy: policy,
      tenantScopePolicy: 'allTenants',
    });
  }
  const { wrapper } = await setup((req) => (req.path.endsWith('/permissions') ? data : undefined));
  const scope = (index: number) =>
    wrapper.get('[data-module="sales.m' + index + '"] [data-action="view"] .scope-link').text();
  expect(scope(0)).toBe('本部门 · 默认 · 跨租户');
  expect(scope(1)).toBe('本部门 · 跨租户');
});

it('distinguishes namesakes in the visible matrix and keeps names stable when filtering', async () => {
  const data = workspace();
  data.modules[1]!.title = data.modules[0]!.title;
  const { wrapper } = await setup((req) => (req.path.endsWith('/permissions') ? data : undefined));
  const moduleLabel = (i: number) => wrapper.get('[data-module="sales.m' + i + '"] th.module').text();
  expect(moduleLabel(0)).toContain('销售管理 / 客户管理 · sales.m0');
  expect(moduleLabel(1)).toContain('销售管理 / 客户管理 · sales.m1');
  wrapper.get('.matrix').getComponent(UiInput).vm.$emit('update:value', 'sales.m0');
  await flushPromises();
  expect(moduleLabel(0)).toContain('销售管理 / 客户管理 · sales.m0');
});

it('does not open a different role when the saved role is absent from the refreshed list', async () => {
  const { wrapper, button, requests, dirty } = await setup((req) =>
    req.path.endsWith('/copy') ? { data: 'not-in-list' } : undefined,
  );
  await button('复制角色').trigger('click');
  await flushPromises();
  const modal = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  modal.getComponent(UiInput).vm.$emit('update:value', '暂不可见');
  await flushPromises();
  modal.vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.get('aside [role="status"]').text()).toContain('未找到目标角色');
  expect(wrapper.find('article').exists()).toBe(false);
  expect(wrapper.find('.role-row[aria-current="true"]').exists()).toBe(false);
  expect(requests.filter((r) => r.path.endsWith('/sales/permissions'))).toHaveLength(1);
  expect(dirty()).toBe(false);
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(wrapper.text()).not.toContain('未找到目标角色');
  expect(wrapper.find('article').exists()).toBe(true);
});
it('retries the targeted role after a failed save refresh without opening the first role', async () => {
  let queries = 0;
  const { wrapper, button, requests } = await setup((req) => {
    if (req.path.endsWith('/copy')) return { data: 'consultant' };
    if (req.path === '/iam.role/query' && ++queries === 2) throw new Error('offline');
  });
  await button('角色成员').trigger('click');
  await flushPromises();
  await button('复制角色').trigger('click');
  await flushPromises();
  const modal = wrapper.findAllComponents(UiModal).find((m) => m.props('open'))!;
  modal.getComponent(UiInput).vm.$emit('update:value', '顾问');
  await flushPromises();
  modal.vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.find('article').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('未找到目标角色');
  await button('重新加载').trigger('click');
  await flushPromises();
  expect(wrapper.get('.role-row[aria-current="true"]').attributes('data-role-id')).toBe('consultant');
  expect(wrapper.get('[role="tab"][aria-selected="true"]').text()).toBe('功能权限');
  expect(requests.filter((r) => r.path.endsWith('/sales/permissions'))).toHaveLength(1);
});

it('does not mistake a failed role action lookup for an unsaved edit', async () => {
  const { wrapper, dirty } = await setup((req) =>
    req.path.endsWith('/actions/consultant') ? Promise.reject(new Error('denied')) : undefined,
  );
  await wrapper.get('[data-role-id="consultant"]').trigger('click');
  await flushPromises();
  expect(dirty()).toBe(false);
  await wrapper.get('[data-role-id="sales"]').trigger('click');
  await flushPromises();
  expect(wrapper.get('.role-row[aria-current="true"]').attributes('data-role-id')).toBe('sales');
  expect(confirmAction).not.toHaveBeenCalled();
});

it('uses the exact scoped role and exposes only its member list in a linked tab', async () => {
  const target = { roleId: 'consultant', selectionKey: 'west', memberTenantId: 'tenant1' };
  const { wrapper, requests } = await setup(
    (req) =>
      req.path.endsWith('/scope-selection/descriptor')
        ? {
            directSelections: [
              { selectionKey: 'opaque', title: '当前租户' },
              { selectionKey: 'west', title: '销售部 · WEST' },
            ],
          }
        : undefined,
    target,
  );
  expect(requests.find((r) => r.path.endsWith('/scope-selection/descriptor'))?.query).toEqual({
    selectionKey: 'west',
  });
  expect(requests.find((r) => r.path === '/iam.role/query')).toMatchObject({
    headers: { 'X-MuYun-Page-Selection': JSON.stringify({ kind: 'roleScope', key: 'west' }) },
    body: { conditions: [{ fieldName: 'id', operator: 'EQ', values: ['consultant'] }] },
  });
  expect(wrapper.text()).toContain('销售部 · WEST');
  expect(wrapper.get('article h2').text()).toBe('销售顾问');
  expect(wrapper.find('aside').exists()).toBe(false);
  expect(wrapper.find('[role="tab"]').exists()).toBe(false);
  expect(wrapper.text()).not.toContain('复制角色');
  expect(wrapper.findComponent(RoleMembersPanel).exists()).toBe(true);
  expect(requests.filter((r) => r.path.endsWith('-members')).map((r) => r.path)).toEqual([
    '/iam.role/consultant/employment-members',
  ]);
});
it.each([
  ['missing', 'not-visible', 'opaque', 'tenant1'],
  ['mismatched-tenant', 'sales', 'opaque', 'tenant2'],
  ['unknown-scope', 'sales', 'forged', 'tenant1'],
  ['inactive', 'retired', 'opaque', 'tenant1'],
])(
  'never substitutes another role or editing surface for a %s member link',
  async (_cause, roleId, selectionKey, memberTenantId) => {
    const { wrapper, requests } = await setup(undefined, { roleId, selectionKey, memberTenantId });
    expect(wrapper.findComponent(RoleMembersPanel).exists()).toBe(false);
    expect(wrapper.text()).not.toContain('新建角色');
    expect(wrapper.text()).not.toContain('基本设置');
    expect(wrapper.find('.role-row').exists()).toBe(false);
    expect(requests.some((r) => r.path.endsWith('-members'))).toBe(false);
  },
);
it('pins the member tenant for a shared platform role', async () => {
  const { requests, wrapper } = await setup(
    (req) =>
      req.path === '/iam.role/query'
        ? {
            records: [{ ...roles[0], ownerScopeType: 'platform', sharePolicy: 'platform' }],
            pageNum: 1,
            pageSize: 1,
            pages: 1,
          }
        : undefined,
    { roleId: 'sales', selectionKey: 'opaque', memberTenantId: 'tenant2' },
  );
  expect(wrapper.getComponent(RoleMembersPanel).props('fixedTenantId')).toBe('tenant2');
  expect(requests.find((r) => r.path.endsWith('/employment-members'))?.query).toEqual({
    targetTenantId: 'tenant2',
  });
});
