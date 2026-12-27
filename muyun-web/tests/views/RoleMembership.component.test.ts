import { flushPromises, mount, type VueWrapper } from '@vue/test-utils';
import { afterEach, expect, it, vi } from 'vitest';
import { defineComponent, h, ref, KeepAlive } from 'vue';
import { provideCurrentUserContext } from '@/platform-admin-runtime/currentUserContext';
import { createWorkbenchRecordNavigation, provideWorkbenchNavigation } from '@muyun/platform-workbench';
import type { ModulePageDrawerContext, ModulePageRecordActionContext } from '@muyun/dynamic-page-runtime';
import type { PersonRoles, Role, RoleAssignmentType } from '@muyun/web-contracts';
import {
  confirmAction,
  showWarningMessage,
  UiCheckbox,
  UiInput,
  UiModal,
  UiSelect,
  UiDatePicker,
  UiRadioGroup,
  UiTextArea,
} from '@muyun/vue-ui-antdv';
import RoleGrantEditor from '@/views/RoleGrantEditor.vue';
import RoleGrantValidity from '@/views/RoleGrantValidity.vue';
import { calendarToInstant } from '@/platform-components/useZonedDateTimeField';
import { resolveBrowserTimeZone } from '@muyun/web-core';
import RoleMembersPanel from '@/views/RoleMembersPanel.vue';
import RoleTenantPicker from '@/views/RoleTenantPicker.vue';
import RoleMemberPicker from '@/views/RoleMemberPicker.vue';
import { userModulePageEnhancement } from '@/platform-admin-runtime/userModulePageEnhancement';
import { employeeModulePageEnhancement } from '@/platform-admin-runtime/employeeModulePageEnhancement';
import { permissionQueryWorkspaceView } from '@/views/permissionQueryWorkspaceView';
import PersonRolesDrawer from '@/platform-admin-runtime/role/PersonRolesDrawer.vue';
import { createRoleGrantClient } from '@/views/roleGrantClient';
import { roleHttp, assignment, workspace } from './roleFixtures';

vi.mock('@muyun/vue-ui-antdv', async (load) => ({
  ...(await load<typeof import('@muyun/vue-ui-antdv')>()),
  confirmAction: vi.fn(async () => true),
  showWarningMessage: vi.fn(),
}));
const cleanup: (() => void)[] = [];
afterEach(() => {
  cleanup.splice(0).forEach((f) => f());
  document.body.replaceChildren();
  vi.clearAllMocks();
});

async function click(wrapper: VueWrapper, name: string) {
  const button = wrapper.findAll('button').find((b) => b.text() === name);
  expect(button).toBeDefined();
  await button!.trigger('click');
  await flushPromises();
}
async function roster(fields: Role = {}, respond?: Parameters<typeof roleHttp>[0]) {
  const { http, requests } = roleHttp(respond);
  const wrapper = mount(RoleMembersPanel, {
    props: {
      role: { version: 4, title: '销售负责人', assignmentType: 'employment', ...fields, id: 'sales' },
      client: createRoleGrantClient(http),
      readonly: false,
    },
    attachTo: document.body,
    global: { stubs: { RoleTenantPicker: true } },
  });
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  return { wrapper, requests };
}

it('collects position IDs for one-job and multi-job employees and preserves pending removals across filters', async () => {
  const { wrapper, requests } = await roster();
  await click(wrapper, '移除');
  await click(wrapper, '添加成员');
  const picker = wrapper.getComponent(RoleMemberPicker);
  const positions = picker.findAllComponents(UiCheckbox);
  expect(positions).toHaveLength(3);
  expect(positions[0]!.props('disabled')).toBe(true);
  expect(positions[1]!.text()).toContain('渠道经理');
  expect(positions[2]!.props('ariaLabel')).toBe('李四 · B003 · 销售部 / 客户顾问');
  expect(positions[2]!.text()).toBe('销售部 / 客户顾问');
  expect(document.body.textContent).toContain('暂无有效任职');
  positions[1]!.vm.$emit('change', true);
  positions[2]!.vm.$emit('change', true);
  await flushPromises();
  picker.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.text()).toContain('新增 2 · 移除 1');
  wrapper.getComponent(UiInput).vm.$emit('update:value', '李四');
  await flushPromises();
  expect(wrapper.findAll('.row')).toHaveLength(1);
  expect(requests.filter((r) => r.method === 'POST' && r.path.endsWith('-members'))).toHaveLength(0);
  await click(wrapper, '保存成员变更');
  const review = vi.mocked(confirmAction).mock.lastCall?.[0].details;
  expect(review?.expanded).toBe(true);
  expect(review?.lines).toHaveLength(3);
  expect(review?.lines.at(-1)).toContain('移除 · 张三 · zsan · 销售部 / 客户经理');
  expect(requests.find((r) => r.method === 'POST' && r.path.endsWith('-members'))?.body).toEqual({
    version: 4,
    changes: [
      { roleId: 'sales', subjectId: 'pos2', expectedUserId: 'user1' },
      { roleId: 'sales', subjectId: 'pos3' },
      {
        roleId: 'sales',
        subjectId: 'pos1',
        removeGrantId: 'grant1',
        grantVersion: 0,
        expectedUserId: 'user1',
      },
    ],
  });
  expect(wrapper.emitted('dirty')?.at(-1)).toEqual([false]);
});

it('describes only additions when saving a new member without any removals', async () => {
  const { wrapper } = await roster();
  await click(wrapper, '添加成员');
  const picker = wrapper.getComponent(RoleMemberPicker);
  picker.findAllComponents(UiCheckbox)[1]!.vm.$emit('change', true);
  await flushPromises();
  picker.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.get('footer').text()).toContain('新增 1 条');
  expect(wrapper.get('footer').text()).not.toContain('移除');
  await click(wrapper, '保存成员变更');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].content).toBe('新增 1 条');
});

it('groups each position once and keeps hidden assignment sources in the removal review', async () => {
  const { wrapper, requests } = await roster();
  expect(wrapper.findAll('.row')).toHaveLength(1);
  expect(wrapper.text()).toContain('1 个任职 · 3 条分配');
  expect(wrapper.get('.row').text().match(/张三/g)).toHaveLength(1);
  wrapper.getComponent(UiSelect).vm.$emit('update:value', 'direct');
  await flushPromises();
  expect(wrapper.get('.row').text()).not.toContain('华东销售组');
  expect(wrapper.text()).toContain('1 个任职 · 1 条分配');
  await click(wrapper, '移除');
  expect(wrapper.get('.row').text()).toContain('保留来源 目录同步 / 来自角色组「华东销售组」');
  expect(wrapper.get('.row').classes()).not.toContain('removed');
  wrapper.getComponent(UiInput).vm.$emit('update:value', '李四');
  await flushPromises();
  await click(wrapper, '保存成员变更');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].content).toBe('移除 1 条。其他来源仍可能提供相同权限。');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].details?.lines).toEqual([
    '移除 · 张三 · zsan · 销售部 / 客户经理 · 保留来源 目录同步 / 来自角色组「华东销售组」',
  ]);
  expect(requests.find((r) => r.method === 'POST')?.body).toEqual({
    version: 4,
    changes: [
      {
        roleId: 'sales',
        subjectId: 'pos1',
        removeGrantId: 'grant1',
        grantVersion: 0,
        expectedUserId: 'user1',
      },
    ],
  });
});

it('keeps positions distinct for the same user and counts accounts separately from jobs', async () => {
  const second = { ...assignment().subject, id: 'pos2', positionTitle: '渠道经理' };
  const { wrapper } = await roster({}, (req) =>
    req.path.endsWith('/employment-members')
      ? [assignment(), assignment({ subject: second, grantId: 'other', source: 'directory' })]
      : undefined,
  );
  expect(wrapper.text()).toContain('2 个任职 · 2 条分配');
  await click(wrapper, '移除');
  expect(wrapper.findAll('.row').map((row) => row.classes().includes('removed'))).toEqual([true, false]);
  expect(wrapper.text()).not.toContain('保留来源');
  const accounts = await roster({ assignmentType: 'account' }, (req) =>
    req.path.endsWith('/account-members')
      ? [assignment({ type: 'account', subject: { id: 'a', username: 'szhang', active: true } })]
      : undefined,
  );
  expect(accounts.wrapper.text()).toContain('1 个账号 · 1 条分配');
  expect(accounts.wrapper.text()).not.toContain('任职信息不可用');
});

it('requires the target tenant before requesting a shared roster and locks it while the draft is dirty', async () => {
  const { wrapper, requests } = await roster({ ownerScopeType: 'platform', sharePolicy: 'platform' });
  expect(requests).toEqual([]);
  const picker = wrapper.getComponent(RoleTenantPicker);
  picker.vm.$emit('update:value', 'tenant-A');
  await flushPromises();
  expect(requests[0]?.query).toEqual({ targetTenantId: 'tenant-A' });
  await click(wrapper, '移除');
  expect(picker.props('disabled')).toBe(true);
  await click(wrapper, '保存成员变更');
  expect(requests.find((r) => r.method === 'POST')?.query).toEqual({ targetTenantId: 'tenant-A' });
  expect(picker.props('disabled')).toBe(false);
  const other = await roster({ ownerScopeType: 'platform', sharePolicy: 'private' });
  expect(other.wrapper.text()).toContain('平台私有角色不能分配');
  expect(other.requests).toEqual([]);
});

it.each(['account', 'employment'] as const)(
  'edits only the permitted %s assignments in the person drawer',
  async (type: RoleAssignmentType) => {
    const id = type === 'account' ? 'user1' : 'e1';
    const moduleAlias = type === 'account' ? 'iam.user' : 'iam.employee';
    const path = `/${moduleAlias}/${id}/roles`;
    const subject = { ...assignment().subject, id: type === 'account' ? id : 'pos1' };
    const person: PersonRoles = {
      tenantId: 't',
      userId: 'user1',
      subjects: [subject],
      roleOrigins: {
        sales: {
          ownerScopeType: 'organization',
          assignmentType: type,
          organizationTitle: '营业部',
          organizationCode: 'EAST',
        },
        second: {
          ownerScopeType: 'organization',
          assignmentType: type,
          organizationTitle: '营业部',
          organizationCode: 'WEST',
        },
      },
      choices: [
        { id: 'sales', title: '销售负责人', roleKind: 'standard', ownerScopeType: 'organization' },
        {
          id: 'second',
          title: '销售负责人',
          roleKind: type === 'employment' ? 'group' : 'standard',
          ownerScopeType: 'organization',
        },
      ],
      assignments: [
        assignment({ type, subject }),
        assignment({ type, subject, grantId: 'directory', source: 'directory' }),
        assignment({ type, subject, grantId: 'via', groupId: 'region', groupTitle: '华东销售组' }),
        assignment({
          type,
          subject,
          grantId: 'managed',
          roleId: 'admin',
          roleTitle: '系统管理员',
          systemManaged: true,
        }),
        assignment({
          type: type === 'account' ? 'employment' : 'account',
          roleId: 'other',
          roleTitle: '跨来源角色',
          grantId: 'alt',
        }),
        ...(type === 'account'
          ? [
              assignment({
                roleId: 'other-group',
                roleTitle: '跨来源角色',
                roleKind: 'group',
                grantId: 'alt-group',
              }),
            ]
          : []),
      ],
    };
    const { http, requests } = roleHttp((req) =>
      req.path === path ? (req.method === 'POST' ? 2 : person) : undefined,
    );
    const operation = vi.fn<ModulePageDrawerContext['setOperation']>();
    const close = vi.fn<ModulePageDrawerContext['setBeforeClose']>();
    const refresh = vi.fn();
    const block = vi.fn();
    const context = {
      record: { id, tenantId: 't' },
      module: { moduleAlias, http, can: () => true },
      setOperation: operation,
      setBeforeClose: close,
      refreshDetailExtensions: refresh,
      setCloseBlocked: block,
    } as unknown as ModulePageDrawerContext;
    const wrapper = mount(PersonRolesDrawer, { props: { context }, attachTo: document.body });
    cleanup.push(() => wrapper.unmount());
    await flushPromises();
    expect(wrapper.getComponent(UiSelect).props('value')).toEqual(['sales']);
    const options = wrapper.getComponent(UiSelect).props('options')!;
    expect(options[0]?.label).toContain('销售负责人 · 营业部 · EAST');
    expect(options[1]?.label).toContain('销售负责人 · 营业部 · WEST');
    expect(wrapper.findAll('.origin')).toHaveLength(type === 'account' ? 5 : 4);
    if (type === 'account') {
      const names = wrapper.findAll('.origin strong').map((r) => r.text());
      expect(names).toContain('跨来源角色');
      expect(names).toContain('跨来源角色（角色组）');
    }
    for (const label of ['目录同步', '华东销售组', '系统维护', '跨来源角色'])
      expect(wrapper.text()).toContain(label);
    wrapper.getComponent(UiSelect).vm.$emit('update:value', ['second']);
    await flushPromises();
    expect(operation.mock.lastCall?.[0]?.summary).toContain('2');
    expect(wrapper.get('.validity').text()).toContain('长期有效 · 设置期限和事由');
    vi.mocked(confirmAction).mockResolvedValueOnce(false);
    expect(await close.mock.lastCall?.[0]?.()).toBe(false);
    expect(requests).toHaveLength(1);
    await operation.mock.lastCall![0]!.actions.find((a) => a.key === 'save')!.run();
    await flushPromises();
    const guard = type === 'employment' ? { expectedUserId: 'user1' } : {};
    expect(requests.filter((r) => r.method === 'POST').map((r) => r.body)).toEqual([
      {
        changes: [
          { subjectId: subject.id, roleId: 'sales', removeGrantId: 'grant1', grantVersion: 0, ...guard },
          { subjectId: subject.id, roleId: 'second', ...guard },
        ],
      },
    ]);
    const review = vi.mocked(confirmAction).mock.lastCall?.[0].details;
    expect(review?.expanded).toBe(true);
    expect(review?.lines[0]).toContain('移除 · 张三 · zsan');
    expect(review?.lines[0]).toContain('营业部 · EAST');
    expect(review?.lines[1]).toContain('添加 · 张三 · zsan');
    expect(review?.lines[1]).toContain('营业部 · WEST');
    if (type === 'employment') expect(review?.lines[1]).toContain('销售部 / 客户经理');
    expect(refresh).toHaveBeenCalledOnce();
    expect(block.mock.calls).toEqual([[true], [false]]);
    expect(await close.mock.lastCall?.[0]?.()).toBe(true);
  },
);

it('opens an inspection tab in the selected membership tenant', async () => {
  const { http } = roleHttp();
  const openPage = vi.fn();
  const wrapper = mount(
    defineComponent({
      setup() {
        provideWorkbenchNavigation({ openPage } as never);
        return () =>
          h(RoleMembersPanel, {
            role: { id: 'sales', title: '销售负责人', assignmentType: 'employment', tenantId: 't1' },
            client: createRoleGrantClient(http),
            readonly: false,
            canInspect: true,
          });
      },
    }),
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  expect(wrapper.text()).toContain('权限查询');
  await click(wrapper, '移除');
  await click(wrapper, '查询已生效权限');
  expect(openPage).toHaveBeenCalledWith(
    expect.objectContaining({
      target: expect.objectContaining({
        moduleAlias: 'iam.permission_query',
        query: expect.objectContaining({ userId: 'user1', tenantId: 't1' }),
      }),
    }),
  );
});
it.each(['iam.user', 'iam.employee'])(
  'guards the %s detail shortcuts and opens the linked account in its own tenant',
  async (moduleAlias) => {
    const { http, requests } = roleHttp((req) =>
      req.path === '/iam.employee/e1/roles' ? { userId: 'user1', tenantId: 't1' } : undefined,
    );
    const can = vi.fn(() => false);
    const openDrawer = vi.fn();
    const openWorkspaceTab = vi.fn();
    const record = moduleAlias === 'iam.employee' ? { id: 'e1' } : { id: 'user1', tenantId: 't1' };
    const context = {
      module: { http, can, moduleAlias },
      record,
      openDrawer,
      openWorkspaceTab,
    } as unknown as ModulePageRecordActionContext;
    const registration =
      moduleAlias === 'iam.user' ? userModulePageEnhancement : employeeModulePageEnhancement;
    const actions = registration.detail!.actions!.filter((action) => action.actionCode === 'manageRoles');
    const assign = actions.find((action) => action.key === 'person-roles');
    const inspect = actions.find((action) => action.key === 'person-permission-inspection');
    const title = moduleAlias === 'iam.user' ? '管理账号角色' : '管理任职角色';
    expect(assign!.title).toBe(title);
    await assign!.run(context);
    await inspect!.run(context);
    expect(openDrawer).not.toHaveBeenCalled();
    expect(openWorkspaceTab).not.toHaveBeenCalled();
    expect(requests).toHaveLength(0);
    can.mockReturnValue(true);
    await assign!.run(context);
    await inspect!.run(context);
    expect(can).toHaveBeenCalledWith('manageRoles', record.id);
    expect(openDrawer).toHaveBeenCalledWith(
      expect.objectContaining({ component: PersonRolesDrawer, title, titleKey: assign!.titleKey }),
    );
    expect(openWorkspaceTab).toHaveBeenCalledWith(permissionQueryWorkspaceView, {
      userId: 'user1',
      tenantId: 't1',
    });
    expect(requests.map((r) => r.path)).toEqual(
      moduleAlias === 'iam.employee' ? ['/iam.employee/e1/roles'] : [],
    );
    expect(inspect!.state?.({ ...record, enabled: false })).toEqual({ visible: false });
    for (const action of actions) {
      expect(
        action.state?.({ id: 'system' }, { module: context.module, currentUser: { system: true } as never }),
      ).toEqual({ visible: moduleAlias !== 'iam.user' });
    }
  },
);

it('keeps employee numbers in a mixed review for two namesakes without accounts', async () => {
  const people = ['A011', 'B003'].map((employeeNo) => ({
    id: employeeNo,
    title: '张三',
    employeeNo,
    positions: [
      {
        ...assignment().subject,
        id: 'job-' + employeeNo,
        employeeId: employeeNo,
        employeeNo,
        username: undefined,
        userId: undefined,
      },
    ],
  }));
  const { wrapper, requests } = await roster({}, (req) => {
    if (req.path.endsWith('/employment-members/candidates')) return { pageNum: 1, pages: 1, records: people };
    if (req.path.endsWith('/employment-members') && req.method !== 'POST')
      return [assignment({ subject: people[0]!.positions[0]! })];
  });
  expect(wrapper.get('.row').text()).toContain('张三 · A011');
  await click(wrapper, '移除');
  await click(wrapper, '添加成员');
  const picker = wrapper.getComponent(RoleMemberPicker);
  const targets = picker.findAllComponents(UiCheckbox);
  expect(targets[0]!.props('disabled')).toBe(true);
  expect(targets[1]!.props('ariaLabel')).toContain('张三 · B003');
  targets[1]!.vm.$emit('change', true);
  await flushPromises();
  picker.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(wrapper.text()).toContain('张三 · B003');
  await click(wrapper, '保存成员变更');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].details?.lines).toEqual([
    '添加 · 张三 · B003 · 销售部 / 客户经理 · 长期有效',
    '移除 · 张三 · A011 · 销售部 / 客户经理',
  ]);
  expect(
    requests.find((r) => r.method === 'POST' && r.path.endsWith('employment-members'))?.body,
  ).toMatchObject({
    changes: [{ subjectId: 'job-B003' }, { subjectId: 'job-A011', removeGrantId: 'grant1', grantVersion: 0 }],
  });
});

it.each([0, 1])(
  'links the correct employee and only offers verification of a committed removal (%i changed)',
  async (changed) => {
    let committed = false;
    const { http } = roleHttp((req) => {
      if (!req.path.endsWith('/employment-members')) return;
      if (req.method === 'POST') {
        committed = true;
        return { data: changed };
      }
      return committed ? [] : [assignment()];
    });
    const definition = workspace();
    definition.matrix!.modules = [
      {
        moduleAlias: 'sales.m0',
        actions: [{ moduleAlias: 'sales.m0', actionCode: 'export', title: '导出', granted: true }],
      },
    ];
    const openPage = vi.fn();
    const openRoute = vi.fn();
    const records = createWorkbenchRecordNavigation(
      () => [
        {
          record: {
            id: 'employee',
            schemeId: 's',
            title: '职员管理',
            openMode: 'tab',
            entryType: 'module',
            moduleAlias: 'iam.employee',
          },
          children: [],
        },
      ],
      () => ({}),
    );
    const wrapper = mount(
      defineComponent({
        setup() {
          provideCurrentUserContext(ref({ userId: 'admin', system: false, tenantId: 't1' }));
          provideWorkbenchNavigation({ openPage, openRoute, records } as never);
          return () =>
            h(RoleMembersPanel, {
              role: {
                id: 'sales',
                title: '销售负责人',
                assignmentType: 'employment',
                tenantId: 't1',
                version: 4,
              },
              client: createRoleGrantClient(http),
              readonly: false,
              canInspect: true,
              definition,
            });
        },
      }),
    );
    cleanup.push(() => wrapper.unmount());
    await flushPromises();
    await click(wrapper, '职员详情');
    expect(openPage.mock.calls[0]?.[0]).toMatchObject({
      pageType: 'dynamic-module',
      target: { moduleAlias: 'iam.employee', pageMode: 'DETAIL' },
      params: { recordId: 'e1' },
    });
    await click(wrapper, '移除');
    await click(wrapper, '保存成员变更');
    expect(wrapper.find('.row').exists()).toBe(false);
    if (!changed) {
      expect(wrapper.find('.verification').exists()).toBe(false);
      return;
    }
    expect(wrapper.get('.verification').text()).toContain('张三 · zsan');
    await click(wrapper, '验证「导出」权限');
    const url = new URL(openRoute.mock.calls[0]![0], 'https://app.test');
    expect(url.pathname).toBe('/iam/permissions');
    expect(Object.fromEntries(url.searchParams)).toEqual({
      workspaceView: 'iam.permissions.account',
      workspacePresentation: 'tab',
      userId: 'user1',
      tenantId: 't1',
      moduleAlias: 'sales.m0',
      actionCode: 'export',
    });
  },
);
it('opens the selected role through its route menu, protects pending edits and drops the old person on reload failure', async () => {
  const subject = assignment().subject;
  const result: PersonRoles = {
    tenantId: 't1',
    userId: 'user1',
    subjects: [subject],
    assignments: [assignment()],
    choices: [{ id: 'sales', title: '销售负责人', roleKind: 'standard', ownerScopeType: 'tenant' }],
    roleOrigins: {
      sales: { ownerScopeType: 'tenant', assignmentType: 'employment', selectionKey: 'opaque' },
    },
  };
  let queries = 0;
  const { http } = roleHttp((req) => {
    if (req.path === '/iam.employee/e1/roles') {
      if (req.method === 'POST') return 1;
      if (++queries > 3) throw new Error('unavailable');
      if (queries === 3) return { ...result, userId: 'user2', subjects: [{ ...subject, userId: 'user2' }] };
      return result;
    }
  });
  const visible = ref(true),
    openPage = vi.fn();
  const records = createWorkbenchRecordNavigation(
    () => [
      {
        record: {
          id: 'roles',
          schemeId: 's',
          title: '角色管理',
          openMode: 'tab',
          entryType: 'route',
          route: '/iam/role',
          moduleAlias: 'iam.role',
        },
        children: [],
      },
    ],
    () => ({}),
  );
  const operation = vi.fn<ModulePageDrawerContext['setOperation']>();
  const context = {
    record: { id: 'e1' },
    module: { moduleAlias: 'iam.employee', http, can: () => true },
    setOperation: operation,
    setBeforeClose: vi.fn(),
    refreshDetailExtensions: vi.fn(),
    setCloseBlocked: vi.fn(),
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(
    defineComponent({
      setup() {
        provideCurrentUserContext(ref({ userId: 'admin', system: false, tenantId: 't1' }));
        provideWorkbenchNavigation({ openPage, records } as never);
        return () => h(KeepAlive, () => (visible.value ? h(PersonRolesDrawer, { context }) : null));
      },
    }),
  );
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  await click(wrapper, '销售负责人');
  expect(openPage.mock.calls[0]?.[0]).toMatchObject({
    target: { route: '/iam/role', query: { roleId: 'sales', selectionKey: 'opaque', memberTenantId: 't1' } },
  });
  const returnToTab = async () => {
    visible.value = false;
    await flushPromises();
    visible.value = true;
    await flushPromises();
  };
  wrapper.getComponent(UiSelect).vm.$emit('update:value', []);
  await returnToTab();
  expect(queries).toBe(1);
  await operation.mock.lastCall?.[0]?.actions.find((a) => a.key === 'save')?.run();
  await flushPromises();
  expect(queries).toBe(2);
  expect(wrapper.text()).toContain('验证权限');
  await returnToTab();
  expect(wrapper.text()).not.toContain('验证权限');
  expect(wrapper.text()).toContain('权限查询');
  await returnToTab();
  expect(queries).toBe(4);
  expect(wrapper.text()).not.toContain('销售负责人');
  expect(wrapper.text()).toContain('重新加载');
});

const futureCalendar = '2099-07-01T14:30:00';
async function editPeriod(wrapper: VueWrapper, index = 0) {
  const button = wrapper.findAllComponents(RoleGrantValidity).filter((item) => item.props('editable'))[
    index
  ]!;
  await button.trigger('click');
  await flushPromises();
  return wrapper.getComponent(RoleGrantEditor);
}
async function setDeadline(editor: Awaited<ReturnType<typeof editPeriod>>, calendar: string, reason: string) {
  editor.getComponent(UiRadioGroup).vm.$emit('update:value', 'until');
  await flushPromises();
  expect(editor.getComponent(UiDatePicker).props('initialTime')).toBe('midnight');
  editor.getComponent(UiDatePicker).vm.$emit('update:value', calendar);
  editor.getComponent(UiTextArea).vm.$emit('update:value', reason);
  await flushPromises();
  editor.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
}
it('renews only the expired manual job grant, checks its revision and keeps the draft until saved', async () => {
  const old = { expiresAt: '2020-03-10T02:00:00Z', expired: true };
  const { wrapper, requests } = await roster({}, (req) =>
    req.path.endsWith('-members') && req.method !== 'POST'
      ? [
          assignment({ ...old, grantVersion: 8 }),
          assignment({ ...old, grantId: 'fromGroup', groupId: 'region', groupTitle: '地区' }),
        ]
      : undefined,
  );
  expect(wrapper.text()).toContain('已到期 · 续期');
  expect(wrapper.findAll('.validity')).toHaveLength(1);
  const editor = await editPeriod(wrapper);
  await setDeadline(editor, '2001-10-04T12:00:00', '');
  expect(editor.getComponent(UiModal).props('confirmDisabled')).toBe(true);
  expect(document.body.textContent).toContain('晚于当前时间');
  const deadline = document.body.querySelector<HTMLInputElement>('.edit-grant input[aria-invalid="true"]')!;
  const message = document.getElementById(deadline.getAttribute('aria-describedby')!);
  expect(message?.getAttribute('role')).toBe('alert');
  expect(message?.textContent).toContain('晚于当前时间');
  expect(document.body.textContent).not.toContain('加载失败');
  await setDeadline(editor, futureCalendar, '  代班  ');
  expect(wrapper.text()).toContain('调整 1 条');
  expect(requests).toHaveLength(1);
  await click(wrapper, '保存成员变更');
  const review = vi.mocked(confirmAction).mock.lastCall![0];
  expect(review.content).toContain('调整 1 条');
  expect(review.details?.lines[0]).toContain('续期');
  expect(review.details?.lines[0]).toContain('→');
  expect(review.details?.lines[0]).toContain('代班');
  expect(requests.find((r) => r.method === 'POST')?.body).toEqual({
    version: 4,
    changes: [
      {
        roleId: 'sales',
        subjectId: 'pos1',
        expectedUserId: 'user1',
        updateGrantId: 'grant1',
        grantVersion: 8,
        expiresAt: calendarToInstant(futureCalendar, resolveBrowserTimeZone()),
        reason: '代班',
      },
    ],
  });
  expect(wrapper.emitted('dirty')?.at(-1)).toEqual([false]);
});

it('does not keep expired inherited authority or apply abandoned dates after removal and undo', async () => {
  const { wrapper } = await roster({}, (req) =>
    req.path.endsWith('-members') && req.method !== 'POST'
      ? [
          assignment(),
          assignment({
            grantId: 'fromGroup',
            groupId: 'region',
            groupTitle: '地区',
            expired: true,
            expiresAt: '2020-03-10T02:00:00Z',
          }),
        ]
      : undefined,
  );
  await setDeadline(await editPeriod(wrapper), futureCalendar, '临时');
  await click(wrapper, '移除');
  expect(wrapper.find('.row.removed').exists()).toBe(true);
  await click(wrapper, '撤销');
  expect(wrapper.text()).toContain('长期有效');
  expect(wrapper.emitted('dirty')?.at(-1)).toEqual([false]);
  await click(wrapper, '移除');
  await click(wrapper, '保存成员变更');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].details?.lines[0]).not.toContain('保留来源');
});

it('applies the deadline to just the selected new position and clears it when discarded', async () => {
  const { wrapper, requests } = await roster();
  await click(wrapper, '添加成员');
  const picker = wrapper.getComponent(RoleMemberPicker);
  picker.findAllComponents(UiCheckbox)[1]!.vm.$emit('change', true);
  await flushPromises();
  picker.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  const term = wrapper.findAll('.validity').find((button) => button.text().includes('设置期限和事由'))!;
  expect(term.text()).toContain('长期有效 · 设置期限和事由');
  expect(term.attributes('aria-label')).toContain(term.text());
  expect(term.attributes('aria-label')).toContain('张三');
  expect(term.attributes('aria-label')).toContain('渠道经理');
  await setDeadline(await editPeriod(wrapper), futureCalendar, '临时');
  expect(wrapper.text()).not.toContain('设置期限和事由');
  expect(wrapper.text()).toContain('新增 1 条');
  await click(wrapper, '保存成员变更');
  expect(requests.find((r) => r.method === 'POST' && r.path.endsWith('-members'))?.body).toEqual({
    version: 4,
    changes: [
      {
        roleId: 'sales',
        subjectId: 'pos2',
        expectedUserId: 'user1',
        expiresAt: calendarToInstant(futureCalendar, resolveBrowserTimeZone()),
        reason: '临时',
      },
    ],
  });
  expect(wrapper.text()).not.toContain('2099');
});
it('requires an explicit permanent choice on the person side and sends the old grant version', async () => {
  const subject = { ...assignment().subject, id: 'user1' };
  const person: PersonRoles = {
    tenantId: 't',
    userId: 'user1',
    subjects: [subject],
    choices: [{ id: 'sales', title: '临时合同导出', roleKind: 'standard', ownerScopeType: 'tenant' }],
    assignments: [
      assignment({
        type: 'account',
        subject,
        roleTitle: '临时合同导出',
        grantVersion: 6,
        expiresAt: '2099-01-01T12:00:00Z',
        reason: '临时',
      }),
    ],
  };
  const { http, requests } = roleHttp((req) => (req.method === 'POST' ? 1 : person));
  const operation = vi.fn<ModulePageDrawerContext['setOperation']>();
  const context = {
    record: { id: 'user1', tenantId: 't' },
    module: { moduleAlias: 'iam.user', http, can: () => true },
    setOperation: operation,
    setBeforeClose: vi.fn(),
    refreshDetailExtensions: vi.fn(),
    setCloseBlocked: vi.fn(),
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(PersonRolesDrawer, { props: { context }, attachTo: document.body });
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  const editor = await editPeriod(wrapper);
  editor.getComponent(UiDatePicker).vm.$emit('update:value', '');
  await flushPromises();
  expect(editor.getComponent(UiModal).props('confirmDisabled')).toBe(true);
  editor.getComponent(UiRadioGroup).vm.$emit('update:value', 'permanent');
  editor.getComponent(UiTextArea).vm.$emit('update:value', '');
  await flushPromises();
  editor.getComponent(UiModal).vm.$emit('confirm');
  await flushPromises();
  expect(operation.mock.lastCall?.[0]?.summary).toContain('1');
  await operation.mock.lastCall![0]!.actions.find((a) => a.key === 'save')!.run();
  expect(requests.find((r) => r.method === 'POST')?.body).toEqual({
    changes: [
      {
        roleId: 'sales',
        subjectId: 'user1',
        updateGrantId: 'grant1',
        grantVersion: 6,
        permanent: true,
      },
    ],
  });
  const review = vi.mocked(confirmAction).mock.lastCall?.[0].details?.lines[0];
  expect(review).toContain('→ 长期有效');
  expect(review).toContain('清除事由');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].content).toContain('其中 1 条改为长期有效');
  expect(vi.mocked(confirmAction).mock.lastCall?.[0].details?.title).toContain(resolveBrowserTimeZone());
});

it('rejects an expired draft both before review and when it expires while confirming', async () => {
  const { wrapper, requests } = await roster();
  await setDeadline(await editPeriod(wrapper), futureCalendar, '临时');
  const now = vi.spyOn(Date, 'now');
  try {
    vi.mocked(confirmAction).mockImplementationOnce(async () => {
      now.mockReturnValue(Date.parse('2100-01-01T00:00:00Z'));
      return true;
    });
    await click(wrapper, '保存成员变更');
    await click(wrapper, '保存成员变更');
    expect(confirmAction).toHaveBeenCalledTimes(1);
    expect(showWarningMessage).toHaveBeenCalledTimes(2);
    expect(requests.some((r) => r.method === 'POST')).toBe(false);
    expect(wrapper.emitted('dirty')?.at(-1)).toEqual([true]);
    expect(wrapper.text()).toContain('已到期');
  } finally {
    now.mockRestore();
  }
});
it('lets an inactive account shed its existing direct assignment but never add or renew', async () => {
  const subject = { ...assignment().subject, id: 'user1', active: false };
  const person: PersonRoles = {
    tenantId: 't',
    subjects: [subject],
    choices: [{ id: 'sales', title: '销售', roleKind: 'standard', ownerScopeType: 'tenant' }],
    assignments: [assignment({ type: 'account', subject, grantVersion: 4 })],
  };
  const { http, requests } = roleHttp((req) => (req.method === 'POST' ? 1 : person));
  const operation = vi.fn<ModulePageDrawerContext['setOperation']>();
  const context = {
    record: { id: 'user1', tenantId: 't' },
    module: { moduleAlias: 'iam.user', http, can: () => true },
    setOperation: operation,
    setBeforeClose: vi.fn(),
    refreshDetailExtensions: vi.fn(),
    setCloseBlocked: vi.fn(),
  } as unknown as ModulePageDrawerContext;
  const wrapper = mount(PersonRolesDrawer, { props: { context }, attachTo: document.body });
  cleanup.push(() => wrapper.unmount());
  await flushPromises();
  expect(wrapper.findComponent(UiSelect).exists()).toBe(false);
  expect(wrapper.find('.validity').exists()).toBe(false);
  await click(wrapper, '移除');
  await click(wrapper, '撤销');
  expect(operation.mock.lastCall?.[0]?.summary).toBeUndefined();
  await click(wrapper, '移除');
  await operation.mock.lastCall![0]!.actions.find((a) => a.key === 'save')!.run();
  expect(requests.find((r) => r.method === 'POST')?.body).toEqual({
    changes: [{ roleId: 'sales', subjectId: 'user1', removeGrantId: 'grant1', grantVersion: 4 }],
  });
});
